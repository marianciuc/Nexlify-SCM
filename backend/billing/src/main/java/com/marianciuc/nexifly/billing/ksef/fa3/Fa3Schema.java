package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.Attributes;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.XMLFilterImpl;

/**
 * Offline validation against the bundled FA(3) XSD ({@code classpath:/ksef/fa3/}, findings section "Validating with
 * the JDK"). The schema is compiled once, with secure processing on, no external DTD or schema access, and imports
 * served from the bundled directory only (a lookup of anything else fails). Bounds of 1 000 and more are read as
 * {@code unbounded} in memory ({@link #loosened}); the bundled files stay byte-identical to the official ones.
 *
 * <p>The loosening is compensated by counting: an element repeated more often than its real bound is a violation.
 *
 * <p>A document is parsed with DOCTYPE declarations disallowed, so no DTD, external entity or entity expansion is
 * ever processed; an {@code xsi:schemaLocation} hint is ignored (the validator only knows the compiled schema).
 */
public final class Fa3Schema {

    static final String DIR = "/ksef/fa3/";
    static final Set<String> BUNDLED = Set.of("schemat.xsd", "StrukturyDanych_v10-0E.xsd",
            "ElementarneTypyDanych_v10-0E.xsd", "KodyKrajow_v10-0E.xsd");

    private Fa3Schema() {
    }

    /** Longest violation message kept; Xerces' enumeration errors otherwise dump the whole code list. */
    static final int MESSAGE_MAX = 300;

    private static final List<String> IMPORTS = Collections.synchronizedList(new ArrayList<>());
    private static volatile Schema schema;
    private static volatile Map<String, Integer> limits;
    private static volatile Set<String> countries;

    /**
     * Validates one FA(3) document; every error (also a not well-formed document, and an element repeated beyond the
     * real FA(3) bound the in-memory loosening lifted) → {@link Fa3ValidationException}. Each violation names the
     * element path ({@code Fa/Podmiot2/Adres/KodKraju}) where the parser knows it.
     */
    public static void validate(byte[] xml) {
        List<String> violations = new ArrayList<>();
        Tracking tracking = null;
        try {
            Validator validator = schema().newValidator();
            validator.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            validator.setResourceResolver(Fa3Schema::refuse);
            tracking = new Tracking(reader(), violations, limits());
            validator.setErrorHandler(new Collecting(violations, tracking));
            validator.validate(new SAXSource(tracking, new InputSource(new ByteArrayInputStream(xml))));
        } catch (SAXException | IOException e) {
            if (violations.isEmpty() || !(e instanceof SAXParseException)) {
                violations.add(e instanceof SAXParseException p ? describe(p, tracking) : shorten(e.getMessage()));
            }
        }
        if (!violations.isEmpty()) {
            throw new Fa3ValidationException(violations);
        }
    }

    /**
     * Compiles the schema now (an application-start hook calls this so that the first issue is not slow and a broken
     * bundle fails the start). A failed compilation is not cached: the next call tries again.
     */
    public static void warmUp() {
        schema();
        limits();
        countryCodes();
    }

    /** The country codes FA(3) accepts ({@code TKodKraju}, from the bundled {@code KodyKrajow_v10-0E.xsd}). */
    public static Set<String> countryCodes() {
        Set<String> c = countries;
        if (c == null) {
            Set<String> out = new TreeSet<>();
            Matcher m = Pattern.compile("<xsd:enumeration value=\"([A-Z]{2})\"")
                    .matcher(read(bundledUrl("KodyKrajow_v10-0E.xsd")));
            while (m.find()) {
                out.add(m.group(1));
            }
            if (out.isEmpty()) {
                throw new IllegalStateException("No country codes in the bundled FA(3) schema");
            }
            c = Set.copyOf(out);
            countries = c;
        }
        return c;
    }

    /** File names of the imports the schema compilation asked for (all served from the classpath). */
    static List<String> resolvedImports() {
        synchronized (IMPORTS) {
            return IMPORTS.stream().distinct().toList();
        }
    }

    /**
     * The XSD text with every {@code maxOccurs} of four or more digits read as {@code unbounded}: the JDK's Xerces
     * expands FA(3)'s bounded repetitions (FaWiersz 10 000, DaneFaKorygowanej 50 000, …) into a DFA it either refuses
     * under secure processing or runs out of heap on. The real bounds are checked by counting instead ({@link #limits}).
     */
    static String loosened(URL url) {
        return read(url).replaceAll("maxOccurs=\"\\d{4,}\"", "maxOccurs=\"unbounded\"");
    }

    /** Element name → the bound of four or more digits the loosening lifted (FaWiersz 10 000, …). */
    static Map<String, Integer> limits() {
        Map<String, Integer> l = limits;
        if (l == null) {
            Map<String, Integer> out = new HashMap<>();
            Pattern p = Pattern.compile("<xsd:element name=\"(\\w+)\"[^>]*?maxOccurs=\"(\\d{4,})\"");
            for (String file : BUNDLED) {
                Matcher m = p.matcher(read(bundledUrl(file)));
                while (m.find()) {
                    out.merge(m.group(1), Integer.parseInt(m.group(2)), Math::min);
                }
            }
            l = Map.copyOf(out);
            limits = l;
        }
        return l;
    }

    private static String read(URL url) {
        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled FA(3) schema " + url, e);
        }
    }

    // ------------------------------------------------------------------------------------------ internals

    private static Schema schema() {
        Schema s = schema;
        if (s == null) {
            synchronized (Fa3Schema.class) {
                if (schema == null) {
                    schema = compile();
                }
                s = schema;
            }
        }
        return s;
    }

    private static Schema compile() {
        try {
            SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setResourceResolver(Fa3Schema::bundled);
            URL main = bundledUrl("schemat.xsd");
            return factory.newSchema(new StreamSource(new StringReader(loosened(main)), main.toExternalForm()));
        } catch (SAXException e) {
            throw new IllegalStateException("The bundled FA(3) schema does not compile", e);
        }
    }

    /** Serves an import or include from the bundled directory; anything else is refused before any I/O. */
    private static LSInput bundled(String type, String namespaceUri, String publicId, String systemId, String baseUri) {
        String file = systemId == null ? "" : systemId.substring(systemId.lastIndexOf('/') + 1);
        boolean relative = systemId != null && !systemId.contains(":");
        boolean besideMain = systemId != null && baseUri != null
                && systemId.equals(baseUri.substring(0, baseUri.lastIndexOf('/') + 1) + file);
        if (!BUNDLED.contains(file) || !(relative || besideMain)) {
            throw new IllegalStateException("FA(3) schema lookup outside the bundled files refused: " + systemId);
        }
        URL url = bundledUrl(file);
        IMPORTS.add(file);
        return new ClasspathInput(publicId, url.toExternalForm(), baseUri, loosened(url));
    }

    /** The validator never needs to resolve anything: every lookup is refused. */
    private static LSInput refuse(String type, String namespaceUri, String publicId, String systemId, String baseUri) {
        throw new IllegalStateException("FA(3) validation lookup refused: " + systemId);
    }

    private static URL bundledUrl(String file) {
        URL url = Fa3Schema.class.getResource(DIR + file);
        if (url == null) {
            throw new IllegalStateException("FA(3) schema not bundled: " + file);
        }
        return url;
    }

    /** Namespace-aware SAX reader with DOCTYPE disallowed and no external entities. */
    private static XMLReader reader() throws SAXException {
        try {
            SAXParserFactory f = SAXParserFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            f.setXIncludeAware(false);
            XMLReader reader = f.newSAXParser().getXMLReader();
            reader.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            reader.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return reader;
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("No secure SAX parser available", e);
        }
    }

    /** {@code Fa/Podmiot2/Adres/KodKraju (line 1, column 812): message}, the message without enumeration dumps. */
    private static String describe(SAXParseException e, Tracking tracking) {
        String where = tracking == null ? "" : tracking.where();
        return (where.isEmpty() ? "" : where + " ") + "(line " + e.getLineNumber() + ", column " + e.getColumnNumber()
                + "): " + shorten(e.getMessage());
    }

    static String shorten(String message) {
        String m = String.valueOf(message).replaceAll("'\\[[^\\]]*\\]'", "(the list in the XSD)");
        return m.length() <= MESSAGE_MAX ? m : m.substring(0, MESSAGE_MAX - 1) + "…";
    }

    /** Keeps validating after an error so that every violation is reported. */
    private record Collecting(List<String> violations, Tracking tracking) implements ErrorHandler {
        @Override
        public void warning(SAXParseException e) {
            // warnings do not make a document invalid
        }

        @Override
        public void error(SAXParseException e) {
            violations.add(describe(e, tracking));
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            violations.add(describe(e, tracking));
            throw e;
        }
    }

    /**
     * Passes the parse through to the validator while keeping the element path (for messages) and counting the
     * children of every element against the bounds the loosening lifted. The path is popped after the validator has
     * seen an end tag, so an error about an element's content still names it.
     */
    private static final class Tracking extends XMLFilterImpl {

        private final Deque<String> path = new ArrayDeque<>();
        private final Deque<Map<String, Integer>> children = new ArrayDeque<>();
        private final List<String> violations;
        private final Map<String, Integer> limits;

        Tracking(XMLReader parent, List<String> violations, Map<String, Integer> limits) {
            super(parent);
            this.violations = violations;
            this.limits = limits;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes atts) throws SAXException {
            Map<String, Integer> siblings = children.peek();
            if (siblings != null) {
                int n = siblings.merge(localName, 1, Integer::sum);
                Integer limit = limits.get(localName);
                if (limit != null && n == limit + 1) {
                    violations.add((where().isEmpty() ? "" : where() + "/") + localName + ": more than " + limit
                            + " occurrences, the FA(3) limit");
                }
            }
            path.push(localName);
            children.push(new HashMap<>());
            super.startElement(uri, localName, qName, atts);
        }

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            super.endElement(uri, localName, qName);
            path.pop();
            children.pop();
        }

        /** The path below the root ({@code Fa/FaWiersz/P_12}); empty at the root. */
        String where() {
            List<String> parts = new ArrayList<>(path);
            Collections.reverse(parts);
            return String.join("/", parts.subList(Math.min(1, parts.size()), parts.size()));
        }
    }

    private record ClasspathInput(String publicId, String systemId, String baseURI, String text) implements LSInput {
        @Override public Reader getCharacterStream() { return null; }
        @Override public void setCharacterStream(Reader characterStream) { }
        @Override public InputStream getByteStream() { return null; }
        @Override public void setByteStream(InputStream byteStream) { }
        @Override public String getStringData() { return text; }
        @Override public void setStringData(String stringData) { }
        @Override public String getSystemId() { return systemId; }
        @Override public void setSystemId(String systemId) { }
        @Override public String getPublicId() { return publicId; }
        @Override public void setPublicId(String publicId) { }
        @Override public String getBaseURI() { return baseURI; }
        @Override public void setBaseURI(String baseURI) { }
        @Override public String getEncoding() { return null; }
        @Override public void setEncoding(String encoding) { }
        @Override public boolean getCertifiedText() { return false; }
        @Override public void setCertifiedText(boolean certifiedText) { }
    }
}
