package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Xml;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;

/** The FA(3) document stored at issue and served by {@code GET /invoices/{id}/xml} (WS-3 Task 9). */
class InvoiceXmlIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    ResultActions xml(String invoiceId, UUID company) throws Exception {
        return mvc.perform(as(get(BASE + "/invoices/{id}/xml", invoiceId), company, "SALES_MANAGER"));
    }

    ResultActions advance(UUID orderId, String amount) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"%s\",\"paidAt\":\"%s\"}"
                        .formatted(orderId, amount, TODAY)));
    }

    ResultActions correctQty(String invoiceId, String lineId, String quantity) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot towaru","lines":[{"invoiceLineId":"%s","quantity":"%s"}]}"""
                        .formatted(lineId, quantity)));
    }

    /** The stored document, after checking that it validates and that {@code xml_sha256} is its hash. */
    byte[] stored(String invoiceId) throws Exception {
        byte[] xml = jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid "
                + "AND doc_kind = 'XML'", byte[].class, invoiceId);
        String sha = jdbc.queryForObject("SELECT xml_sha256 FROM invoices WHERE id = ?::uuid", String.class, invoiceId);
        String docSha = jdbc.queryForObject("SELECT sha256 FROM invoice_documents WHERE invoice_id = ?::uuid "
                + "AND doc_kind = 'XML'", String.class, invoiceId);
        assertThat(sha).isEqualTo(sha256(xml)).isEqualTo(docSha);
        Fa3Schema.validate(xml);
        return xml;
    }

    int xmlDocs(String invoiceId) {
        return jdbc.queryForObject("SELECT count(*) FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'",
                Integer.class, invoiceId);
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /** 10 pcs at 100.00 / 23 %, all issued. */
    Order delivered() {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.wz(l, 10, TODAY).publish();
        return o;
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void directInvoiceStoresXmlAndSha256() throws Exception {
        Order o = delivered();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        String id = inv.get("id").asString();

        Document doc = Fa3Xml.parse(stored(id));
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_2")).isEqualTo("FV/" + period() + "/00001");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:RodzajFaktury")).isEqualTo("VAT");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_13_1")).isEqualTo("1000.00");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_14_1")).isEqualTo("230.00");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_15")).isEqualTo("1230.00");
        assertThat(Fa3Xml.text(doc, "//f:Podmiot1/f:DaneIdentyfikacyjne/f:NIP")).isEqualTo("7122903451");
        assertThat(Fa3Xml.text(doc, "//f:Podmiot1/f:Adres/f:AdresL1")).isEqualTo("ul. Zemborzycka 112, 20-445 Lublin");
        assertThat(Fa3Xml.text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:NIP")).isEqualTo("5833012343");
        assertThat(Fa3Xml.text(doc, "//f:Podmiot2/f:Adres/f:AdresL1")).isEqualTo("ul. Marynarki Polskiej 55");
        assertThat(Fa3Xml.text(doc, "//f:Podmiot2/f:Adres/f:AdresL2")).isEqualTo("80-557 Gdańsk");
        assertThat(Fa3Xml.text(doc, "//f:Platnosc/f:TerminPlatnosci/f:Termin")).isEqualTo(TODAY.plusDays(14).toString());
        assertThat(Fa3Xml.text(doc, "//f:Platnosc/f:RachunekBankowy/f:NrRB")).isEqualTo("PL27114020040000300201355387");

        byte[] served = xml(id, seller).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("application/xml")))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"FV_" + period().replace('/', '_') + "_00001.xml\""))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(served).isEqualTo(stored(id));
    }

    @Test
    void advanceAndCorrectionStoreXml() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        String zal = body(advance(o.id, "615.00").andExpect(status().isCreated())).get("id").asString();

        Document zalDoc = Fa3Xml.parse(stored(zal));
        assertThat(Fa3Xml.text(zalDoc, "//f:Fa/f:RodzajFaktury")).isEqualTo("ZAL");
        assertThat(Fa3Xml.text(zalDoc, "//f:Fa/f:P_13_1")).isEqualTo("500.00");
        assertThat(Fa3Xml.text(zalDoc, "//f:Fa/f:P_14_1")).isEqualTo("115.00");
        assertThat(Fa3Xml.text(zalDoc, "//f:Fa/f:P_15")).isEqualTo("615.00");
        assertThat(Fa3Xml.text(zalDoc, "//f:Platnosc/f:DataZaplaty")).isEqualTo(TODAY.toString());
        assertThat(Fa3Xml.text(zalDoc, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1230.00");
        assertThat(Fa3Xml.text(zalDoc, "//f:Zamowienie/f:ZamowienieWiersz/f:P_11NettoZ")).isEqualTo("1000.00");
        assertThat(Fa3Xml.count(zalDoc, "//f:FaWiersz")).isZero();

        // 4 of 10 delivered: the settlement invoice deducts 492.00 of the advance and nothing is due
        o.wz(l, 4, TODAY).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        Document rozDoc = Fa3Xml.parse(stored(roz.get("id").asString()));
        assertThat(Fa3Xml.text(rozDoc, "//f:Fa/f:RodzajFaktury")).isEqualTo("ROZ");
        assertThat(Fa3Xml.text(rozDoc, "//f:FakturaZaliczkowa/f:NrKSeFZN")).isEqualTo("1");
        assertThat(Fa3Xml.text(rozDoc, "//f:FakturaZaliczkowa/f:NrFaZaliczkowej")).isEqualTo("FZ/" + period() + "/0001");
        assertThat(Fa3Xml.text(rozDoc, "//f:FaWiersz/f:P_11")).isEqualTo("400.00");
        assertThat(Fa3Xml.text(rozDoc, "//f:Fa/f:P_13_1")).isEqualTo("0.00");
        assertThat(Fa3Xml.text(rozDoc, "//f:Fa/f:P_14_1")).isEqualTo("0.00");
        assertThat(Fa3Xml.text(rozDoc, "//f:Fa/f:P_15")).isEqualTo(roz.get("gross").asString()).isEqualTo("0.00");

        // the settlement invoice corrected: KOR_ROZ with a before/after pair, original outside KSeF
        String lineId = roz.get("lines").get(0).get("id").asString();
        String kor = body(correctQty(roz.get("id").asString(), lineId, "3").andExpect(status().isCreated()))
                .get("id").asString();
        Document korDoc = Fa3Xml.parse(stored(kor));
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR_ROZ");
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:PrzyczynaKorekty")).isEqualTo("Zwrot towaru");
        assertThat(Fa3Xml.text(korDoc, "//f:DaneFaKorygowanej/f:NrFaKorygowanej")).isEqualTo("FV/" + period() + "/00001");
        assertThat(Fa3Xml.text(korDoc, "//f:DaneFaKorygowanej/f:NrKSeFN")).isEqualTo("1");
        assertThat(Fa3Xml.text(korDoc, "//f:FaWiersz[1]/f:StanPrzed")).isEqualTo("1");
        assertThat(Fa3Xml.text(korDoc, "//f:FaWiersz[1]/f:P_8B")).isEqualTo("4");
        assertThat(Fa3Xml.text(korDoc, "//f:FaWiersz[2]/f:P_8B")).isEqualTo("3");
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:P_13_1")).isEqualTo("-100.00");
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:P_14_1")).isEqualTo("-23.00");
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:P_15")).isEqualTo("-123.00");

        // the advance corrected: KOR_ZAL
        String zalLine = body(read(zal)).get("lines").get(0).get("id").asString();
        String korZal = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", zal), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"450.0000"}]}"""
                        .formatted(zalLine))).andExpect(status().isCreated())).get("id").asString();
        Document korZalDoc = Fa3Xml.parse(stored(korZal));
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR_ZAL");
        assertThat(Fa3Xml.text(korZalDoc, "//f:DaneFaKorygowanej/f:NrFaKorygowanej")).isEqualTo("FZ/" + period() + "/0001");
        assertThat(Fa3Xml.count(korZalDoc, "//f:FaWiersz")).isEqualTo(2);
    }

    @Test
    void rozThatDeductsNothingStillReferencesTheOpenAdvance() throws Exception {
        // the advance is split over 23 % and 8 %; the first settlement consumes its 23 % part, the second one delivers
        // only 23 % goods again: an advance remains open (at 8 %), so it is a ROZ, but it deducts nothing
        Order o = new Order();
        UUID a = o.line("A", "szt.", 2, 2, "100.0000", "200.00", "23");
        o.line("B", "szt.", 1, 1, "100.0000", "100.00", "8");
        o.publish();
        String zal = body(advance(o.id, "54.00").andExpect(status().isCreated())).get("number").asString();
        o.wz(a, 1, TODAY).publish();
        body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        o.wz(a, 1, TODAY).publish();

        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice_advances WHERE invoice_id = ?::uuid", Integer.class,
                roz.get("id").asString())).isZero();
        Document doc = Fa3Xml.parse(stored(roz.get("id").asString()));
        assertThat(Fa3Xml.count(doc, "//f:FakturaZaliczkowa")).isEqualTo(1);
        assertThat(Fa3Xml.text(doc, "//f:FakturaZaliczkowa/f:NrFaZaliczkowej")).isEqualTo(zal);
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_13_1")).isEqualTo("100.00");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_15")).isEqualTo("123.00");
    }

    @Test
    void proformaXmlIs404() throws Exception {
        Order o = delivered();
        String pro = body(issue(o.id, "PROFORMA").andExpect(status().isCreated())).get("id").asString();

        xml(pro, seller).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INVOICE_XML_NOT_AVAILABLE"));
        assertThat(xmlDocs(pro)).isZero();
        assertThat(jdbc.queryForObject("SELECT xml_sha256 FROM invoices WHERE id = ?::uuid", String.class, pro)).isNull();
    }

    @Test
    void xmlEndpointIsIssuerOnly() throws Exception {
        Order o = delivered();
        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        UUID other = UUID.randomUUID();

        xml(id, other).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(header().doesNotExist("Content-Disposition"));
        xml(UUID.randomUUID().toString(), seller).andExpect(status().isNotFound());
        mvc.perform(as(get(BASE + "/invoices/{id}/xml", id), seller, "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk());
        mvc.perform(as(get(BASE + "/invoices/{id}/xml", id), seller, "BUYER")).andExpect(status().isForbidden());
    }

    @Test
    void seededInvoiceWithoutXmlGetsItLazily() throws Exception {
        Order o = delivered();
        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        // an invoice as a seed or a pre-V3 issue leaves it: no XML, no hash, no per-rate totals
        jdbc.update("DELETE FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'", id);
        jdbc.update("DELETE FROM invoice_rate_totals WHERE invoice_id = ?::uuid", id);
        jdbc.update("UPDATE invoices SET xml_sha256 = NULL WHERE id = ?::uuid", id);

        byte[] first = xml(id, seller).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] second = xml(id, seller).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        assertThat(first).isEqualTo(stored(id)).isEqualTo(second);
        assertThat(xmlDocs(id)).isEqualTo(1);
        Document doc = Fa3Xml.parse(first);
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_13_1")).isEqualTo("1000.00");
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_14_1")).isEqualTo("230.00");
    }

    @Test
    void invalidXmlIs422RollsBackAndConsumesNoNumber() throws Exception {
        Order o = delivered();
        // a country code FA(3) does not know passes every business check and fails only the XSD
        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Hurtownia Bałtyk", "5833012343", "ul. Długa 1", "00-001", "Warszawa", "ZZ");
        o.publish();

        issue(o.id, "DIRECT").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_XML_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("xml"))
                .andExpect(jsonPath("$.errors[*].message", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.containsString("KodKraju"))));

        assertThat(sequence("FV")).isZero();
        assertThat(invoiceRows()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, o.id))
                .isZero();

        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Hurtownia Bałtyk & Syn <Gdańsk>", "5833012343", "ul. Długa 1", "00-001", "Warszawa", "PL");
        o.publish();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(inv.get("number").asString()).isEqualTo("FV/" + period() + "/00001");
        assertThat(Fa3Xml.text(Fa3Xml.parse(stored(inv.get("id").asString())),
                "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isEqualTo("Hurtownia Bałtyk & Syn <Gdańsk>");
    }

    @Test
    void buyerWithoutNipGetsBrakId() throws Exception {
        Order o = delivered();
        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Jan Kowalski", null, null, null, null, null);
        o.publish();

        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();

        Document doc = Fa3Xml.parse(stored(id));
        assertThat(Fa3Xml.text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:BrakID")).isEqualTo("1");
        assertThat(Fa3Xml.count(doc, "//f:Podmiot2/f:Adres")).isZero();
        assertThat(List.of(Fa3Xml.text(doc, "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa"))).containsExactly("Jan Kowalski");
    }
}
