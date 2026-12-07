package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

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
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;

/**
 * Offline validation against the bundled FA(3) XSD ({@code classpath:/ksef/fa3/}, findings section "Validating with
 * the JDK"). The schema is compiled once, with secure processing on, no external DTD or schema access, and imports
 * served from the bundled directory only (a lookup of anything else fails). Bounds of 1 000 and more are read as
 * {@code unbounded} in memory ({@link #loosened}); the bundled files stay byte-identical to the official ones.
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

    /** Validates one FA(3) document; every error (also a not well-formed document) → {@link Fa3ValidationException}. */
    public static void validate(byte[] xml) {
        List<String> violations = new ArrayList<>();
        try {
            Validator validator = Holder.SCHEMA.newValidator();
            validator.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            validator.setResourceResolver(Fa3Schema::refuse);
            validator.setErrorHandler(new Collecting(violations));
            validator.validate(new SAXSource(reader(), new InputSource(new ByteArrayInputStream(xml))));
        } catch (SAXException | IOException e) {
            if (violations.isEmpty() || !(e instanceof SAXParseException)) {
                violations.add(e instanceof SAXParseException p ? describe(p) : String.valueOf(e.getMessage()));
            }
        }
        if (!violations.isEmpty()) {
            throw new Fa3ValidationException(violations);
        }
    }

    /** File names of the imports the schema compilation asked for (all served from the classpath). */
    static List<String> resolvedImports() {
        return List.copyOf(Holder.IMPORTS);
    }

    /**
     * The XSD text with every {@code maxOccurs} of four or more digits read as {@code unbounded}: the JDK's Xerces
     * expands FA(3)'s bounded repetitions (FaWiersz 10 000, DaneFaKorygowanej 50 000, …) into a DFA it either refuses
     * under secure processing or runs out of heap on. No invoice we build gets near those bounds; KSeF checks them.
     */
    static String loosened(URL url) {
        try (InputStream in = url.openStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return text.replaceAll("maxOccurs=\"\\d{4,}\"", "maxOccurs=\"unbounded\"");
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled FA(3) schema " + url, e);
        }
    }

    // ------------------------------------------------------------------------------------------ internals

    /** Compiled once, on first use. */
    private static final class Holder {
        static final List<String> IMPORTS = Collections.synchronizedList(new ArrayList<>());
        static final Schema SCHEMA = compile();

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
        Holder.IMPORTS.add(file);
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

    private static String describe(SAXParseException e) {
        return "line " + e.getLineNumber() + ", column " + e.getColumnNumber() + ": " + e.getMessage();
    }

    /** Keeps validating after an error so that every violation is reported. */
    private record Collecting(List<String> violations) implements ErrorHandler {
        @Override
        public void warning(SAXParseException e) {
            // warnings do not make a document invalid
        }

        @Override
        public void error(SAXParseException e) {
            violations.add(describe(e));
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXException {
            violations.add(describe(e));
            throw e;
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
