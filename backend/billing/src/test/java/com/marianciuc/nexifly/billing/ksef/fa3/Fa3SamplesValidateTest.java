package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringWriter;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.SAXException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bundled FA(3) schemas compile offline and accept the five golden samples (Task 9 builds against them).
 * Any attempt to reach the network while resolving an import fails the test.
 */
class Fa3SamplesValidateTest {

    static final String SCHEMA_DIR = "/ksef/fa3/";
    static final String NS = "http://crd.gov.pl/wzor/2025/06/25/13775/";

    private static Schema schema;

    @BeforeAll
    static void compileSchema() throws Exception {
        SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "file,jar"); // no http
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        List<String> requested = new ArrayList<>();
        factory.setResourceResolver(classpathOnly(requested));
        URL main = Fa3SamplesValidateTest.class.getResource(SCHEMA_DIR + "schemat.xsd");
        assertThat(main).isNotNull();
        schema = factory.newSchema(new StreamSource(new java.io.StringReader(loosened(main)), main.toExternalForm()));
        assertThat(requested).contains("StrukturyDanych_v10-0E.xsd", "ElementarneTypyDanych_v10-0E.xsd",
                "KodyKrajow_v10-0E.xsd");
    }

    @ParameterizedTest
    @ValueSource(strings = {"vat.xml", "vat-brakid.xml", "zal.xml", "roz.xml", "kor.xml"})
    void everySampleValidatesOffline(String sample) throws Exception {
        Validator validator = schema.newValidator();
        try (InputStream in = sample(sample)) {
            validator.validate(new StreamSource(in));
        }
    }

    @Test
    void removingRodzajFakturyFailsValidation() throws Exception {
        Document document = parse("vat.xml");
        Node rodzaj = document.getElementsByTagNameNS(NS, "RodzajFaktury").item(0);
        rodzaj.getParentNode().removeChild(rodzaj);

        Validator validator = schema.newValidator();
        assertThatThrownBy(() -> validator.validate(new StreamSource(new ByteArrayInputStream(serialize(document)))))
                .isInstanceOf(SAXException.class)
                .hasMessageContaining("RodzajFaktury");
    }

    @Test
    void unknownRateCodeFailsValidation() throws Exception {
        Document document = parse("vat.xml");
        document.getElementsByTagNameNS(NS, "P_12").item(0).setTextContent("ZW");

        Validator validator = schema.newValidator();
        assertThatThrownBy(() -> validator.validate(new StreamSource(new ByteArrayInputStream(serialize(document)))))
                .isInstanceOf(SAXException.class);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "schemat.xsd, f01430dbabf3f67646d4f72e84aef984759cd15a3fcd3a4069c25494496eae6d",
            "StrukturyDanych_v10-0E.xsd, cb08348374598e1e716e086c40d740390fb9e1bfa3aba1f4ec4cba0e1ef6d60f",
            "ElementarneTypyDanych_v10-0E.xsd, 8daf4d3771de200b26b697294cc906a2add3de9acfbbd97f4b1bd4fc0e5ecb2f",
            "KodyKrajow_v10-0E.xsd, 1d41a1b3184188f2d20a51d3afde26204dda182ec5dacf018204dcc9870dc644"})
    void bundledSchemasMatchTheRecordedChecksums(String file, String sha256) throws Exception {
        try (InputStream in = Fa3SamplesValidateTest.class.getResourceAsStream(SCHEMA_DIR + file)) {
            assertThat(in).as(file).isNotNull();
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(in.readAllBytes());
            assertThat(java.util.HexFormat.of().formatHex(digest)).isEqualTo(sha256);
        }
    }

    static InputStream sample(String name) {
        InputStream in = Fa3SamplesValidateTest.class.getResourceAsStream(SCHEMA_DIR + "samples/" + name);
        assertThat(in).as(name).isNotNull();
        return in;
    }

    private static Document parse(String sample) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        try (InputStream in = sample(sample)) {
            return factory.newDocumentBuilder().parse(in);
        }
    }

    private static byte[] serialize(Document document) throws Exception {
        StringWriter out = new StringWriter();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document), new StreamResult(out));
        return out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Serves imports from the bundled directory only; an http(s) system id that is not bundled fails. */
    static LSResourceResolver classpathOnly(List<String> requested) {
        return (type, namespaceURI, publicId, systemId, baseURI) -> {
            String file = systemId.substring(systemId.lastIndexOf('/') + 1);
            if (systemId.startsWith("http")) {
                throw new IllegalStateException("network lookup attempted: " + systemId);
            }
            URL url = Fa3SamplesValidateTest.class.getResource(SCHEMA_DIR + file);
            if (url == null) {
                throw new IllegalStateException("schema not bundled: " + systemId);
            }
            requested.add(file);
            return new ClasspathInput(publicId, url.toExternalForm(), baseURI, loosened(url));
        };
    }

    /**
     * FA(3) bounds some repetitions at 1 000–50 000 (FaWiersz 10 000, DaneFaKorygowanej 50 000, …) inside optional
     * multi-element sequences, so the JDK's Xerces expands them into a DFA of ~70 000 positions: with secure processing
     * it refuses (maxOccurLimit 5 000), without it the heap runs out. Bounds of 1 000 and more are read as
     * {@code unbounded} — a loosening no invoice we build can reach; KSeF still checks the exact bounds on receipt.
     * The bundled files stay byte-identical to the official ones (findings, section Schemas).
     */
    static String loosened(URL url) {
        try (InputStream in = url.openStream()) {
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            return text.replaceAll("maxOccurs=\"\\d{4,}\"", "maxOccurs=\"unbounded\"");
        } catch (IOException e) {
            throw new IllegalStateException(e);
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
