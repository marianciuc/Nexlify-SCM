package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.InputStream;
import java.io.StringWriter;

import javax.xml.XMLConstants;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bundled FA(3) schemas compile offline and accept the five golden samples (Task 1); since Task 9 through
 * {@link Fa3Schema}, the validator the builder uses.
 */
class Fa3SamplesValidateTest {

    static final String SCHEMA_DIR = "/ksef/fa3/";
    static final String NS = "http://crd.gov.pl/wzor/2025/06/25/13775/";

    @ParameterizedTest
    @ValueSource(strings = {"vat.xml", "vat-brakid.xml", "zal.xml", "roz.xml", "kor.xml"})
    void everySampleValidatesOffline(String sample) throws Exception {
        Fa3Schema.validate(Fa3BuilderTest.sample(sample));
        assertThat(Fa3Schema.resolvedImports()).contains("StrukturyDanych_v10-0E.xsd",
                "ElementarneTypyDanych_v10-0E.xsd", "KodyKrajow_v10-0E.xsd");
    }

    @Test
    void removingRodzajFakturyFailsValidation() throws Exception {
        Document document = parse("vat.xml");
        Node rodzaj = document.getElementsByTagNameNS(NS, "RodzajFaktury").item(0);
        rodzaj.getParentNode().removeChild(rodzaj);

        assertThatThrownBy(() -> Fa3Schema.validate(serialize(document)))
                .isInstanceOf(Fa3ValidationException.class)
                .hasMessageContaining("RodzajFaktury");
    }

    @Test
    void unknownRateCodeFailsValidation() throws Exception {
        Document document = parse("vat.xml");
        document.getElementsByTagNameNS(NS, "P_12").item(0).setTextContent("ZW");

        assertThatThrownBy(() -> Fa3Schema.validate(serialize(document)))
                .isInstanceOf(Fa3ValidationException.class);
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

    @Test
    void loosenedReadsOnlyFourDigitBoundsAsUnbounded() {
        String loose = Fa3Schema.loosened(Fa3SamplesValidateTest.class.getResource(SCHEMA_DIR + "schemat.xsd"));
        assertThat(loose).doesNotContainPattern("maxOccurs=\"\\d{4,}\"")
                .contains("maxOccurs=\"100\"").contains("maxOccurs=\"unbounded\"");
    }

    private static Document parse(String sample) throws Exception {
        return Fa3BuilderTest.parse(Fa3BuilderTest.sample(sample));
    }

    private static byte[] serialize(Document document) throws Exception {
        StringWriter out = new StringWriter();
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        factory.newTransformer().transform(new DOMSource(document), new StreamResult(out));
        return out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
