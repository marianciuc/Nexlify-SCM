package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
        // the amount due of the ROZ before this correction; money goes back, so no seller payment terms
        assertThat(Fa3Xml.text(korDoc, "//f:Fa/f:P_15ZK")).isEqualTo("0.00");
        assertThat(Fa3Xml.count(korDoc, "//f:Fa/f:Platnosc")).isZero();
        String kor2 = body(correctQty(roz.get("id").asString(), lineId, "2").andExpect(status().isCreated()))
                .get("id").asString();
        Document kor2Doc = Fa3Xml.parse(stored(kor2));
        assertThat(Fa3Xml.text(kor2Doc, "//f:Fa/f:P_15ZK")).isEqualTo("-123.00");
        assertThat(Fa3Xml.text(kor2Doc, "//f:FaWiersz[1]/f:P_8B")).isEqualTo("3");

        // the advance corrected: KOR_ZAL
        String zalLine = body(read(zal)).get("lines").get(0).get("id").asString();
        String korZal = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", zal), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"450.0000"}]}"""
                        .formatted(zalLine))).andExpect(status().isCreated())).get("id").asString();
        Document korZalDoc = Fa3Xml.parse(stored(korZal));
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:RodzajFaktury")).isEqualTo("KOR_ZAL");
        assertThat(Fa3Xml.text(korZalDoc, "//f:DaneFaKorygowanej/f:NrFaKorygowanej")).isEqualTo("FZ/" + period() + "/0001");
        assertThat(Fa3Xml.count(korZalDoc, "//f:FaWiersz")).isZero();
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:P_13_1")).isEqualTo("-50.00");
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:P_14_1")).isEqualTo("-11.50");
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:P_15")).isEqualTo("-61.50");
        assertThat(Fa3Xml.text(korZalDoc, "//f:Fa/f:P_15ZK")).isEqualTo("615.00");
        // the order the advance declared, repeated unchanged: a StanPrzedZ row, then the same row after
        assertThat(Fa3Xml.text(korZalDoc, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1230.00");
        assertThat(Fa3Xml.count(korZalDoc, "//f:ZamowienieWiersz")).isEqualTo(2);
        assertThat(Fa3Xml.text(korZalDoc, "//f:ZamowienieWiersz[1]/f:StanPrzedZ")).isEqualTo("1");
        assertThat(Fa3Xml.count(korZalDoc, "//f:ZamowienieWiersz[2]/f:StanPrzedZ")).isZero();
        for (String field : List.of("P_7Z", "P_8AZ", "P_8BZ", "P_9AZ", "P_11NettoZ", "P_11VatZ", "P_12Z")) {
            assertThat(Fa3Xml.text(korZalDoc, "//f:ZamowienieWiersz[1]/f:" + field))
                    .isEqualTo(Fa3Xml.text(korZalDoc, "//f:ZamowienieWiersz[2]/f:" + field))
                    .isEqualTo(Fa3Xml.text(zalDoc, "//f:ZamowienieWiersz[1]/f:" + field));
        }
        // even after the order changed in inventory: the rows come from the advance's stored document
        com.marianciuc.nexifly.billing.direct.InvoiceSource.Line ol = o.lines.getFirst();
        o.lines.set(0, new com.marianciuc.nexifly.billing.direct.InvoiceSource.Line(ol.orderLineId(), ol.lineNo(),
                ol.productId(), ol.sku(), "Towar zmieniony", ol.unit(), ol.baseUnit(), ol.quantity(), ol.baseQuantity(),
                ol.issuedBase(), new BigDecimal("200.0000"), new BigDecimal("2000.00"), new BigDecimal("2460.00"),
                ol.vatRate()));
        o.publish();
        String korZal2 = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", zal), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"400.0000"}]}"""
                        .formatted(zalLine))).andExpect(status().isCreated())).get("id").asString();
        Document korZal2Doc = Fa3Xml.parse(stored(korZal2));
        assertThat(Fa3Xml.text(korZal2Doc, "//f:Fa/f:P_15ZK")).isEqualTo("553.50");
        assertThat(Fa3Xml.text(korZal2Doc, "//f:Fa/f:P_15")).isEqualTo("-61.50");
        assertThat(Fa3Xml.count(korZal2Doc, "//f:ZamowienieWiersz")).isEqualTo(2);
        assertThat(Fa3Xml.text(korZal2Doc, "//f:ZamowienieWiersz[2]/f:P_11NettoZ")).isEqualTo("1000.00");
        assertThat(Fa3Xml.text(korZal2Doc, "//f:ZamowienieWiersz[2]/f:P_7Z")).isEqualTo("Towar A");
        assertThat(Fa3Xml.text(korZal2Doc, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1230.00");
    }

    @Test
    void rozReferencesEveryAdvanceOfTheOrderEvenOneItDoesNotDeduct() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        String zal1 = body(advance(o.id, "123.00").andExpect(status().isCreated())).get("id").asString();
        String zal2 = body(advance(o.id, "123.00").andExpect(status().isCreated())).get("id").asString();
        o.wz(l, 1, TODAY).publish();
        body(issue(o.id, "DIRECT").andExpect(status().isCreated())); // consumes the first advance
        o.wz(l, 1, TODAY).publish();

        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(jdbc.queryForList("SELECT DISTINCT advance_invoice_id::text FROM invoice_advances "
                + "WHERE invoice_id = ?::uuid", String.class, roz.get("id").asString())).containsExactly(zal2);
        Document doc = Fa3Xml.parse(stored(roz.get("id").asString()));
        assertThat(Fa3Xml.count(doc, "//f:FakturaZaliczkowa")).isEqualTo(2);
        assertThat(Fa3Xml.text(doc, "//f:FakturaZaliczkowa[1]/f:NrFaZaliczkowej")).isEqualTo(number(zal1));
        assertThat(Fa3Xml.text(doc, "//f:FakturaZaliczkowa[2]/f:NrFaZaliczkowej")).isEqualTo(number(zal2));
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:P_15")).isEqualTo("0.00");
    }

    String number(String invoiceId) {
        return jdbc.queryForObject("SELECT number FROM invoices WHERE id = ?::uuid", String.class, invoiceId);
    }

    @Test
    void invalidSellerProfileIs422BeforeANumberIsTaken() throws Exception {
        jdbc.update("UPDATE company_profiles SET nip = '7122903452' WHERE company_id = ?", seller);
        Order o = delivered().publish();

        issue(o.id, "DIRECT").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SELLER_DATA_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("seller.nip"));
        Order open = new Order();
        open.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        open.publish();
        advance(open.id, "100.00").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_SELLER_DATA_INVALID"));

        assertThat(sequence("FV")).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(invoiceRows()).isZero();
        // a pro forma is no VAT invoice and has no FA(3) document: not checked
        issue(o.id, "PROFORMA").andExpect(status().isCreated());
    }

    @Test
    void buyerCountryIsCheckedAndUpperCased() throws Exception {
        Order o = delivered();
        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Hurtownia Bałtyk", "5833012343", "ul. Długa 1", "00-001", "Warszawa", "ZZ");
        o.publish();

        issue(o.id, "DIRECT").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_BUYER_DATA_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("buyer.country"));
        assertThat(sequence("FV")).isZero();

        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Handelshaus Nord", null, "Hafenstraße 1", "20457", "Hamburg", "de");
        o.publish();
        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        assertThat(Fa3Xml.text(Fa3Xml.parse(stored(id)), "//f:Podmiot2/f:Adres/f:KodKraju")).isEqualTo("DE");
        assertThat(jdbc.queryForObject("SELECT buyer_country FROM invoices WHERE id = ?::uuid", String.class, id))
                .isEqualTo("DE");
    }

    @Test
    void concurrentFirstReadsStoreOneDocument() throws Exception {
        Order o = delivered();
        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        jdbc.update("DELETE FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'", id);
        jdbc.update("UPDATE invoices SET xml_sha256 = NULL WHERE id = ?::uuid", id);
        long version = jdbc.queryForObject("SELECT version FROM invoices WHERE id = ?::uuid", Long.class, id);

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<byte[]>> reads = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                reads.add(pool.submit(() -> {
                    go.await();
                    return xml(id, seller).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                }));
            }
            go.countDown();
            byte[] first = reads.getFirst().get();
            for (java.util.concurrent.Future<byte[]> r : reads) {
                assertThat(r.get()).isEqualTo(first);
            }
            assertThat(first).isEqualTo(stored(id));
        } finally {
            pool.shutdownNow();
        }
        assertThat(xmlDocs(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM invoices WHERE id = ?::uuid", Long.class, id))
                .isEqualTo(version + 1);
        // a later read neither rebuilds nor touches the invoice
        byte[] again = xml(id, seller).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(again).isEqualTo(stored(id));
        assertThat(jdbc.queryForObject("SELECT version FROM invoices WHERE id = ?::uuid", Long.class, id))
                .isEqualTo(version + 1);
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
        // a product name of blanks passes every business check and fails only the XSD (P_7: at least one character)
        com.marianciuc.nexifly.billing.direct.InvoiceSource.Line l = o.lines.getFirst();
        o.lines.set(0, new com.marianciuc.nexifly.billing.direct.InvoiceSource.Line(l.orderLineId(), l.lineNo(),
                l.productId(), l.sku(), "   ", l.unit(), l.baseUnit(), l.quantity(), l.baseQuantity(), l.issuedBase(),
                l.unitNetPrice(), l.lineNet(), l.lineGross(), l.vatRate()));
        o.publish();

        issue(o.id, "DIRECT").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_XML_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("xml"))
                .andExpect(jsonPath("$.errors[*].message", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("Fa/FaWiersz/P_7 (line "))));

        assertThat(sequence("FV")).isZero();
        assertThat(invoiceRows()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, o.id))
                .isZero();

        o.lines.set(0, l);
        o.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Hurtownia Bałtyk & Syn <Gdańsk>", "5833012343", "ul. Długa 1", "00-001", "Warszawa", "PL");
        o.publish();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(inv.get("number").asString()).isEqualTo("FV/" + period() + "/00001");
        assertThat(Fa3Xml.text(Fa3Xml.parse(stored(inv.get("id").asString())),
                "//f:Podmiot2/f:DaneIdentyfikacyjne/f:Nazwa")).isEqualTo("Hurtownia Bałtyk & Syn <Gdańsk>");
    }

    /** WS-3 Task 12 (D): an unreadable stored advance document is a 422 naming the advance, never a 500. */
    @Test
    void korZalOfAnAdvanceWithAnUnreadableStoredDocumentIs422NamingIt() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        JsonNode zal = body(advance(o.id, "615.00").andExpect(status().isCreated()));
        String zalId = zal.get("id").asString();
        jdbc.update("UPDATE invoice_documents SET content = ? WHERE invoice_id = ?::uuid AND doc_kind = 'XML'",
                "<Faktura><Fa><P_2>truncated".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                zalId);
        String zalLine = zal.get("lines").get(0).get("id").asString();
        int before = sequence("FK");

        mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", zalId), seller, "COMPANY_FINANCE")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"450.0000"}]}"""
                        .formatted(zalLine)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_XML_INVALID"))
                .andExpect(jsonPath("$.errors[*].message", org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.containsString(zal.get("number").asString()))));
        assertThat(sequence("FK")).isEqualTo(before);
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
