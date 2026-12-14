package com.marianciuc.nexifly.billing.ksef.fa3;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderLine;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Invoice.OrderValue;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Reads the {@code Zamowienie} an advance invoice declared back from its stored FA(3) document — the immutable record
 * a correction of that advance (KOR_ZAL) repeats. Parsed with DOCTYPE disallowed, no external entities, no XInclude.
 */
public final class Fa3Orders {

    private Fa3Orders() {
    }

    /** The order of a ZAL document (rows without {@code StanPrzedZ}); null when the document declares none. */
    public static OrderValue read(byte[] xml) {
        Document doc = parse(xml);
        NodeList orders = doc.getElementsByTagNameNS(Fa3Builder.NS, "Zamowienie");
        if (orders.getLength() == 0) {
            return null;
        }
        Element order = (Element) orders.item(0);
        List<OrderLine> lines = new ArrayList<>();
        for (Node n = order.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element row && "ZamowienieWiersz".equals(row.getLocalName())
                    && text(row, "StanPrzedZ") == null) {
                lines.add(new OrderLine(lines.size() + 1, text(row, "P_7Z"), text(row, "P_8AZ"),
                        decimal(row, "P_8BZ"), decimal(row, "P_9AZ"), decimal(row, "P_11NettoZ"),
                        decimal(row, "P_11VatZ"), Fa3Codes.fromP12(text(row, "P_12Z")), false));
            }
        }
        return new OrderValue(decimal(order, "WartoscZamowienia"), lines);
    }

    private static Document parse(byte[] xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            return f.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalStateException("Cannot read a stored FA(3) document", e);
        }
    }

    /** Text of the direct child {@code name}; null when absent. */
    private static String text(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) {
                return e.getTextContent().trim();
            }
        }
        return null;
    }

    private static BigDecimal decimal(Element parent, String name) {
        String t = text(parent, name);
        return t == null || t.isEmpty() ? null : new BigDecimal(t);
    }
}
