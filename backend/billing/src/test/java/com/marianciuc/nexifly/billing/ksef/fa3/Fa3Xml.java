package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Set;
import java.util.TreeSet;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

/** Reading FA(3) documents in tests: a secure parse (no DTDs, no external entities) and XPath with prefix {@code f}. */
public final class Fa3Xml {

    public static final String NS = Fa3Builder.NS;

    private Fa3Xml() {
    }

    public static byte[] sample(String name) throws Exception {
        try (InputStream in = Fa3Xml.class.getResourceAsStream("/ksef/fa3/samples/" + name)) {
            if (in == null) {
                throw new IllegalStateException("sample not bundled: " + name);
            }
            return in.readAllBytes();
        }
    }

    public static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    /** Local names of all elements. */
    public static Set<String> elements(Document doc) {
        Set<String> out = new TreeSet<>();
        NodeList all = doc.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            out.add(all.item(i).getLocalName());
        }
        return out;
    }

    public static String text(Document doc, String path) throws Exception {
        return (String) xpath().evaluate(path, doc, XPathConstants.STRING);
    }

    public static int count(Document doc, String path) throws Exception {
        return ((Double) xpath().evaluate("count(" + path + ")", doc, XPathConstants.NUMBER)).intValue();
    }

    private static XPath xpath() {
        XPath x = XPathFactory.newInstance().newXPath();
        x.setNamespaceContext(new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                return "f".equals(prefix) ? NS : XMLConstants.NULL_NS_URI;
            }

            @Override
            public String getPrefix(String uri) {
                return null;
            }

            @Override
            public Iterator<String> getPrefixes(String uri) {
                return null;
            }
        });
        return x;
    }
}
