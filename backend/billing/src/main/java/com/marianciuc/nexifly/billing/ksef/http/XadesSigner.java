package com.marianciuc.nexifly.billing.ksef.http;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.PrivateKey;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import javax.xml.XMLConstants;
import javax.xml.crypto.dom.DOMStructure;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLObject;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfo;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * XAdES-BES enveloped signature with the JDK XML DSig API — no DSS, no Santuario: exclusive C14N, RSA-SHA256, SHA-256
 * digests, and a hand-built {@code xades:QualifyingProperties/SignedProperties} (SigningTime, SigningCertificateV2)
 * referenced from {@code SignedInfo} with {@code Type="http://uri.etsi.org/01903#SignedProperties"}.
 * Used for the KSeF {@code AuthTokenRequest} ({@code POST /auth/xades-signature}).
 */
public class XadesSigner {

    static final String XADES_NS = "http://uri.etsi.org/01903/v1.3.2#";
    static final String SIGNED_PROPERTIES_TYPE = "http://uri.etsi.org/01903#SignedProperties";
    private static final String SHA256_URI = DigestMethod.SHA256;

    public byte[] sign(byte[] xml, X509Certificate certificate, PrivateKey key) {
        try {
            Document document = parse(xml);
            String suffix = UUID.randomUUID().toString();
            String signatureId = "Signature-" + suffix;
            String signedPropertiesId = "SignedProperties-" + suffix;

            XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
            DigestMethod sha256 = factory.newDigestMethod(SHA256_URI, null);
            Transform excC14n = factory.newTransform(CanonicalizationMethod.EXCLUSIVE, (TransformParameterSpec) null);
            Reference documentReference = factory.newReference("", sha256,
                    List.of(factory.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null), excC14n),
                    null, "Reference-" + suffix);
            Reference propertiesReference = factory.newReference("#" + signedPropertiesId, sha256, List.of(excC14n),
                    SIGNED_PROPERTIES_TYPE, null);
            SignedInfo signedInfo = factory.newSignedInfo(
                    factory.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null),
                    factory.newSignatureMethod(SignatureMethod.RSA_SHA256, null),
                    List.of(documentReference, propertiesReference));

            KeyInfoFactory keyInfoFactory = factory.getKeyInfoFactory();
            KeyInfo keyInfo = keyInfoFactory.newKeyInfo(
                    List.of(keyInfoFactory.newX509Data(List.of(certificate))));

            Element qualifying = qualifyingProperties(document, certificate, signatureId, signedPropertiesId);
            Element signedProperties = (Element) qualifying.getFirstChild();
            XMLObject object = factory.newXMLObject(List.of(new DOMStructure(qualifying)), null, null, null);

            DOMSignContext context = new DOMSignContext(key, document.getDocumentElement());
            context.setDefaultNamespacePrefix("ds");
            context.setIdAttributeNS(signedProperties, null, "Id");
            factory.newXMLSignature(signedInfo, keyInfo, List.of(object), signatureId, null).sign(context);
            return serialize(document);
        } catch (Exception e) {
            throw new IllegalStateException("XAdES signing failed: " + e.getMessage(), e);
        }
    }

    private static Element qualifyingProperties(Document document, X509Certificate certificate, String signatureId,
                                                String signedPropertiesId) throws CertificateEncodingException {
        Element qualifying = document.createElementNS(XADES_NS, "xades:QualifyingProperties");
        qualifying.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xades", XADES_NS);
        qualifying.setAttribute("Target", "#" + signatureId);
        Element signedProperties = append(qualifying, XADES_NS, "xades:SignedProperties");
        signedProperties.setAttribute("Id", signedPropertiesId);
        Element signatureProperties = append(signedProperties, XADES_NS, "xades:SignedSignatureProperties");
        append(signatureProperties, XADES_NS, "xades:SigningTime")
                .setTextContent(Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        Element certDigest = append(append(append(signatureProperties, XADES_NS, "xades:SigningCertificateV2"),
                XADES_NS, "xades:Cert"), XADES_NS, "xades:CertDigest");
        append(certDigest, XMLSignature.XMLNS, "ds:DigestMethod").setAttribute("Algorithm", SHA256_URI);
        append(certDigest, XMLSignature.XMLNS, "ds:DigestValue").setTextContent(
                Base64.getEncoder().encodeToString(KsefCrypto.sha256(certificate.getEncoded())));
        return qualifying;
    }

    private static Element append(Element parent, String ns, String qualifiedName) {
        Element child = parent.getOwnerDocument().createElementNS(ns, qualifiedName);
        parent.appendChild(child);
        return child;
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setExpandEntityReferences(false);
        factory.setXIncludeAware(false);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    /** Identity transform with secure processing on and no external DTD or stylesheet access. */
    private static byte[] serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Transformer transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toByteArray();
    }
}
