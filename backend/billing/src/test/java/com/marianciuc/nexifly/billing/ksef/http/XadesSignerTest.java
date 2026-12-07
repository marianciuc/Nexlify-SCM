package com.marianciuc.nexifly.billing.ksef.http;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;

import com.marianciuc.nexifly.billing.ksef.TestNips;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XadesSignerTest {

    private static final String DS = XMLSignature.XMLNS;
    private static final String XADES = "http://uri.etsi.org/01903/v1.3.2#";
    private static final String NIP = TestNips.random();
    private static final SelfSignedCertificates.Generated CERT = SelfSignedCertificates.generate(NIP, "Probe Seller");
    private static final String AUTH_REQUEST = """
            <?xml version="1.0" encoding="utf-8"?>
            <AuthTokenRequest xmlns="http://ksef.mf.gov.pl/auth/token/2.0">
              <Challenge>20251207-CR-461EA5B000-537A6BA15D-D7</Challenge>
              <ContextIdentifier>
                <Nip>%s</Nip>
              </ContextIdentifier>
              <SubjectIdentifierType>certificateSubject</SubjectIdentifierType>
            </AuthTokenRequest>
            """.formatted(NIP);

    private final XadesSigner signer = new XadesSigner();

    @Test
    void signatureValidatesWithJdkXmlDsig() throws Exception {
        Document signed = parse(signer.sign(AUTH_REQUEST.getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey()));

        assertThat(validate(signed)).isTrue();
        Element signature = only(signed, DS, "Signature");
        assertThat(signature.getParentNode()).isEqualTo(signed.getDocumentElement()); // enveloped
        assertThat(only(signed, DS, "SignatureMethod").getAttribute("Algorithm"))
                .isEqualTo("http://www.w3.org/2001/04/xmldsig-more#rsa-sha256");
        assertThat(only(signed, DS, "CanonicalizationMethod").getAttribute("Algorithm"))
                .isEqualTo("http://www.w3.org/2001/10/xml-exc-c14n#");
        assertThat(only(signed, DS, "X509Certificate").getTextContent().replaceAll("\\s", ""))
                .isEqualTo(Base64.getEncoder().encodeToString(CERT.certificate().getEncoded()));
    }

    @Test
    void signedPropertiesAreReferencedAndCarrySigningCertificateDigest() throws Exception {
        Document signed = parse(signer.sign(AUTH_REQUEST.getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey()));

        Element signedProperties = only(signed, XADES, "SignedProperties");
        String id = signedProperties.getAttribute("Id");
        assertThat(id).isNotBlank();
        Element propertiesReference = null;
        NodeList references = signed.getElementsByTagNameNS(DS, "Reference");
        for (int i = 0; i < references.getLength(); i++) {
            Element reference = (Element) references.item(i);
            if ("http://uri.etsi.org/01903#SignedProperties".equals(reference.getAttribute("Type"))) {
                propertiesReference = reference;
            }
        }
        assertThat(references.getLength()).isEqualTo(2);
        assertThat(propertiesReference).isNotNull();
        assertThat(propertiesReference.getAttribute("URI")).isEqualTo("#" + id);

        assertThat(only(signed, XADES, "SigningTime").getTextContent()).isNotBlank();
        Element certDigest = only(signed, XADES, "CertDigest");
        String expected = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(CERT.certificate().getEncoded()));
        assertThat(certDigest.getElementsByTagNameNS(DS, "DigestValue").item(0).getTextContent()).isEqualTo(expected);
        assertThat(((Element) certDigest.getElementsByTagNameNS(DS, "DigestMethod").item(0)).getAttribute("Algorithm"))
                .isEqualTo("http://www.w3.org/2001/04/xmlenc#sha256");
        Element target = only(signed, XADES, "QualifyingProperties");
        assertThat(target.getAttribute("Target")).isEqualTo("#" + only(signed, DS, "Signature").getAttribute("Id"));
    }

    @Test
    void tamperedDocumentFailsValidation() throws Exception {
        Document signed = parse(signer.sign(AUTH_REQUEST.getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey()));
        Element nip = (Element) signed.getElementsByTagNameNS("http://ksef.mf.gov.pl/auth/token/2.0", "Nip").item(0);
        nip.setTextContent("1234567854");

        assertThat(validate(signed)).isFalse();
    }

    @Test
    void tamperedSigningTimeFailsValidation() throws Exception {
        Document signed = parse(signer.sign(AUTH_REQUEST.getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey()));
        assertThat(validate(signed)).isTrue();

        // the signed properties are covered by the signature (second Reference): moving the signing time breaks it
        only(signed, XADES, "SigningTime").setTextContent("2020-01-01T00:00:00Z");

        assertThat(validate(signed)).isFalse();
    }

    @Test
    void documentTypeDeclarationsAreRefused() {
        String withDoctype = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/hosts\">]><r>&x;</r>";
        assertThatThrownBy(() -> signer.sign(withDoctype.getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void malformedXmlIsRejected() {
        assertThatThrownBy(() -> signer.sign("<not-closed>".getBytes(StandardCharsets.UTF_8), CERT.certificate(),
                CERT.privateKey())).isInstanceOf(IllegalStateException.class);
    }

    private static boolean validate(Document signed) throws Exception {
        Element signature = only(signed, DS, "Signature");
        DOMValidateContext context = new DOMValidateContext(CERT.certificate().getPublicKey(), signature);
        context.setIdAttributeNS(only(signed, XADES, "SignedProperties"), null, "Id");
        XMLSignature xmlSignature = XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(context);
        return xmlSignature.validate(context);
    }

    private static Element only(Document document, String ns, String localName) {
        NodeList nodes = document.getElementsByTagNameNS(ns, localName);
        assertThat(nodes.getLength()).as(localName).isEqualTo(1);
        return (Element) nodes.item(0);
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }
}
