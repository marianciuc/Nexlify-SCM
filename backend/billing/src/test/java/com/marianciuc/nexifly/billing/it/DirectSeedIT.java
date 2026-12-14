package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Xml;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;

/**
 * The dev seed {@code db/seed/R__billing_direct_invoices_seed.sql} (Agro-Pol, order ZS/2026/12/0001 of inventory V914)
 * against the real code: it applies twice without a change, the seeded advance has no FA(3) document until it is read
 * (then it is built from the order and validates), a settlement invoice deducts it by its KSeF number, and a correction
 * of the advance (KOR_ZAL) repeats the order from that lazily built document.
 */
class DirectSeedIT extends DirectInvoiceItBase {

    static final UUID AGRO_POL = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final UUID ORDER = UUID.fromString("91400000-0000-0000-0000-000000000030");
    static final UUID LINE_1 = UUID.fromString("91400000-0000-0000-0000-000000000031");
    static final UUID LINE_2 = UUID.fromString("91400000-0000-0000-0000-000000000032");
    static final String PRO = "91600000-0000-0000-0000-000000000001";
    static final String ZAL = "91600000-0000-0000-0000-000000000002";
    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    void applySeed() throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/seed/R__billing_direct_invoices_seed.sql"));
        }
    }

    int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    InvoiceSource order(int issued1, int issued2) {
        InvoiceSource.Counterparty buyer = new InvoiceSource.Counterparty(
                UUID.fromString("91400000-0000-0000-0000-000000000001"), "Hurtownia Północ sp. z o.o.", "5841234561",
                "ul. Portowa 12", "70-001", "Szczecin", "PL");
        List<InvoiceSource.Line> lines = List.of(
                new InvoiceSource.Line(LINE_1, 1, UUID.fromString("30000000-0000-0000-0000-000000000001"), "FS-23-500",
                        "Folia stretch 23 µm, 500 mm, 2,4 kg", "szt.", "szt.", 60, 60, issued1, new BigDecimal("18.0500"),
                        new BigDecimal("1083.00"), new BigDecimal("1332.09"), "23"),
                new InvoiceSource.Line(LINE_2, 2, UUID.fromString("30000000-0000-0000-0000-000000000007"), "RN-M-100",
                        "Rękawice nitrylowe M, 100 szt.", "szt.", "szt.", 10, 10, issued2, new BigDecimal("24.7000"),
                        new BigDecimal("247.00"), new BigDecimal("303.81"), "23"));
        List<InvoiceSource.Issue> issues = issued1 + issued2 == 0 ? List.of() : List.of(new InvoiceSource.Issue(
                UUID.randomUUID(), "WZ/1", TODAY, TODAY.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant(),
                List.of(new InvoiceSource.IssueLine(LINE_1, issued1), new InvoiceSource.IssueLine(LINE_2, issued2))));
        return new InvoiceSource(ORDER, AGRO_POL, "ZS/2026/12/0001", issued1 + issued2 == 0 ? "CONFIRMED" : "PARTIALLY_ISSUED",
                LocalDate.of(2026, 12, 1), null, 21, null, new BigDecimal("1330.00"), new BigDecimal("1635.90"), buyer,
                lines, issues);
    }

    @Test
    void theSeedAppliesTwiceAndTheSeededAdvanceIsBuiltCorrectedAndSettled() throws Exception {
        // the shared demo profile (billing's own demo seed) the invoice seed relies on
        jdbc.update("""
                INSERT INTO company_profiles (company_id, name, nip, address, iban, kyb_risk, kyb_verified, verified_at)
                VALUES (?, 'Agro-Pol S.A.', '7122903451', 'ul. Rolnicza 7, 70-001 Szczecin',
                        'PL84101010230000261395123456', 'LOW', true, now()) ON CONFLICT DO NOTHING""", AGRO_POL);
        applySeed();
        int invoices = count("SELECT count(*) FROM invoices WHERE issuer_company_id = '" + AGRO_POL + "'");
        applySeed();
        assertThat(count("SELECT count(*) FROM invoices WHERE issuer_company_id = '" + AGRO_POL + "'")).isEqualTo(invoices)
                .isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT number || ' ' || ksef_status FROM invoices WHERE issuer_company_id = ? "
                + "ORDER BY number", String.class, AGRO_POL)).containsExactly("FZ/2026/12/0001 ACCEPTED",
                "PRO/2026/12/0001 NOT_APPLICABLE");
        assertThat(count("SELECT last_no FROM invoice_sequences WHERE issuer_company_id = '" + AGRO_POL
                + "' AND series = 'FZ' AND period = '2026-12'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM invoice_documents WHERE invoice_id = '" + ZAL + "'")).isEqualTo(1); // the UPO
        org.mockito.Mockito.doReturn(order(0, 0)).when(inventory).fetch(AGRO_POL, ORDER);

        // (a) no XML until it is read; the first read builds it from the order, valid, and stores it once
        assertThat(count("SELECT count(*) FROM invoice_documents WHERE invoice_id = '" + ZAL + "' AND doc_kind = 'XML'"))
                .isZero();
        byte[] xml = mvc.perform(as(get(BASE + "/invoices/{id}/xml", ZAL), AGRO_POL, "COMPANY_FINANCE"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Fa3Schema.validate(xml);
        Document zal = Fa3Xml.parse(xml);
        assertThat(Fa3Xml.text(zal, "//f:Fa/f:RodzajFaktury")).isEqualTo("ZAL");
        assertThat(Fa3Xml.text(zal, "//f:Fa/f:P_15")).isEqualTo("1000.00");
        assertThat(Fa3Xml.text(zal, "//f:Fa/f:P_13_1")).isEqualTo("813.01");
        assertThat(Fa3Xml.text(zal, "//f:Fa/f:P_14_1")).isEqualTo("186.99");
        assertThat(Fa3Xml.text(zal, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1635.90");
        assertThat(Fa3Xml.count(zal, "//f:ZamowienieWiersz")).isEqualTo(2);
        assertThat(Fa3Xml.text(zal, "//f:Podmiot1/f:Adres/f:AdresL1")).isEqualTo("ul. Rolnicza 7");
        assertThat(Fa3Xml.text(zal, "//f:Podmiot1/f:Adres/f:AdresL2")).isEqualTo("70-001 Szczecin");
        assertThat(count("SELECT count(*) FROM invoice_documents WHERE invoice_id = '" + ZAL + "' AND doc_kind = 'XML'"))
                .isEqualTo(1);

        // (b) the advance corrected: KOR_ZAL repeats the order of that document (the advance's only line)
        String zalLine = jdbc.queryForObject("SELECT id::text FROM invoice_lines WHERE invoice_id = ?::uuid", String.class, ZAL);
        JsonNode korZal = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", ZAL), AGRO_POL, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Zwrot części zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"650.0000"}]}"""
                        .formatted(zalLine))).andExpect(status().isCreated()));
        assertThat(korZal.get("faKind").asString()).isEqualTo("KOR_ZAL");
        byte[] korXml = mvc.perform(as(get(BASE + "/invoices/{id}/xml", korZal.get("id").asString()), AGRO_POL, "COMPANY_FINANCE"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Fa3Schema.validate(korXml);
        Document kor = Fa3Xml.parse(korXml);
        assertThat(Fa3Xml.text(kor, "//f:Fa/f:P_15ZK")).isEqualTo("1000.00");
        assertThat(Fa3Xml.text(kor, "//f:Zamowienie/f:WartoscZamowienia")).isEqualTo("1635.90");
        assertThat(Fa3Xml.count(kor, "//f:ZamowienieWiersz")).isEqualTo(4); // two rows before, two after

        // (c) everything delivered: the settlement invoice deducts what is left of the seeded advance, by its KSeF number
        org.mockito.Mockito.doReturn(order(60, 10)).when(inventory).fetch(AGRO_POL, ORDER);
        JsonNode roz = body(mvc.perform(as(post(BASE + "/direct-invoices"), AGRO_POL, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"DIRECT\"}".formatted(ORDER))).andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(jdbc.queryForList("SELECT DISTINCT advance_invoice_id::text FROM invoice_advances WHERE invoice_id = ?::uuid",
                String.class, roz.get("id").asString())).containsExactly(ZAL);
        byte[] rozXml = jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'",
                byte[].class, roz.get("id").asString());
        Fa3Schema.validate(rozXml);
        Document rozDoc = Fa3Xml.parse(rozXml);
        assertThat(Fa3Xml.text(rozDoc, "//f:FakturaZaliczkowa/f:NrKSeFFaZaliczkowej"))
                .isEqualTo(jdbc.queryForObject("SELECT ksef_number FROM invoices WHERE id = ?::uuid", String.class, ZAL))
                .matches("7122903451-\\d{8}-[0-9A-F]{12}-[0-9A-F]{2}");
        assertThat(Fa3Xml.count(rozDoc, "//f:Fa/f:Rozliczenie")).isZero();
        assertThat(Fa3Xml.text(rozDoc, "//f:Fa/f:P_15")).isEqualTo(roz.get("gross").asString());
        // the pro forma stays a document without XML
        assertThat(count("SELECT count(*) FROM invoice_documents WHERE invoice_id = '" + PRO + "'")).isZero();
    }
}
