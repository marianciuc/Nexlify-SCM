package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * KP/KW, RK and the payment demand over HTTP on a real PostgreSQL (WS-4 Task 11): the download headers and file names,
 * the 404 and 409 answers, the audit of a demand and the bounds of {@code deadlineDays}. The layout itself is in the
 * unit tests of {@code settlement.pdf}.
 */
@Tag("integration")
class SettlementPdfIT extends SettlementItBase {

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today);
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    private MockHttpServletResponse download(String path, UUID company, String roles) throws Exception {
        return mvc.perform(as(get(BASE + path), company, roles)).andReturn().getResponse();
    }

    private static String text(MockHttpServletResponse r) throws Exception {
        PdfReader reader = new PdfReader(r.getContentAsByteArray());
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        StringBuilder all = new StringBuilder();
        for (int p = 1; p <= reader.getNumberOfPages(); p++) {
            all.append(extractor.getTextFromPage(p)).append(' ');
        }
        return all.toString().replaceAll("\\s+", " ");
    }

    private static void assertPdfHeaders(MockHttpServletResponse r, String fileName) {
        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getContentType()).isEqualTo("application/pdf");
        assertThat(r.getHeader("Content-Disposition")).startsWith("inline").contains("filename=\"" + fileName + "\"");
        assertThat(r.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(r.getHeader("Cache-Control")).contains("no-store");
        assertThat(new String(r.getContentAsByteArray(), 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1))
                .isEqualTo("%PDF-");
    }

    /** A KP of 300.00 from {@code buyer} allocated to a fresh invoice; returns the payment view and the invoice number. */
    private JsonNode kpForInvoice(String registerId, JsonNode invoice) throws Exception {
        Map<String, Object> in = cash("IN", registerId, "300.00", today);
        in.put("purpose", "COUNTERPARTY");
        in.put("counterpartyId", buyer.toString());
        in.put("allocations", List.of(row("SALES_INVOICE", invoice.get("id").asString(), "300.00")));
        return paid(in);
    }

    @Test
    void kpPdfDownloads() throws Exception {
        String register = cashRegister("K1", today.minusDays(5), "1000.00");
        JsonNode invoice = fv615(buyer);
        JsonNode kp = kpForInvoice(register, invoice);
        MockHttpServletResponse r = download("/payment-journal/" + kp.get("id").asString() + "/pdf", seller, "SALES_MANAGER");
        assertPdfHeaders(r, "KP_K1_%d_0001.pdf".formatted(today.getYear()));
        String t = text(r);
        assertThat(t).contains("KP — Dowód wpłaty").contains("KP/K1/%d/0001".formatted(today.getYear()))
                .contains("300,00 zł").contains(invoice.get("number").asString()).contains("Agro-Pol sp. z o.o.")
                .contains("ORYGINA").contains("KOPIA");
        // a cancelled document is still printable, marked
        assertThat(body(cancelPayment(kp.get("id").asString(), "Pomyłka")).get("status").asString()).isEqualTo("CANCELLED");
        MockHttpServletResponse cancelled = download("/payment-journal/" + kp.get("id").asString() + "/pdf", seller, FINANCE);
        assertThat(text(cancelled)).contains("ANULOWANY").contains("Pomyłka");
    }

    @Test
    void bankPaymentPdfIs404() throws Exception {
        JsonNode bank = paid(transfer("IN", buyer, "100.00", today));
        MockHttpServletResponse r = download("/payment-journal/" + bank.get("id").asString() + "/pdf", seller, FINANCE);
        assertThat(r.getStatus()).isEqualTo(404);
        assertThat(r.getContentAsString()).contains("PAYMENT_PDF_NOT_AVAILABLE");
    }

    @Test
    void rkPdfDownloads() throws Exception {
        String register = cashRegister("K1", today.minusDays(5), "1000.00");
        paid(cash("IN", register, "250.00", today));
        JsonNode report = body(send(post(BASE + "/cash-registers/{id}/reports", register),
                Map.of("periodTo", today.toString()), FINANCE));
        String id = report.get("id").asString();
        MockHttpServletResponse r = download("/cash-reports/" + id + "/pdf", seller, "WAREHOUSE_SUPERVISOR");
        assertPdfHeaders(r, "RK_K1_%d_001.pdf".formatted(today.getYear()));
        String t = text(r);
        assertThat(t).contains("Raport kasowy nr RK/K1/%d/001".formatted(today.getYear())).contains("Kasa: K1 Kasa K1")
                .contains("Dokument testowy").doesNotContain("OTWARTY PONOWNIE");
        assertThat(t.replace(" ", "")).contains("Stankasynakoniecokresu1250,00");
        // reopened: a draft with the banner
        send(post(BASE + "/cash-reports/{id}/reopen", id), Map.of("reason", "Brakujący dokument"), "COMPANY_ADMIN");
        paid(cash("IN", register, "50.00", today));
        String draft = text(download("/cash-reports/" + id + "/pdf", seller, FINANCE));
        assertThat(draft).contains("RAPORT OTWARTY PONOWNIE").contains("Brakuj").contains("ROBOCZY");
    }

    /** An overdue direct invoice of {@code buyer}: due after 1 day, the clock then 10 days on. Returns its view. */
    private JsonNode overdueInvoice() throws Exception {
        JsonNode inv = directInvoice(buyer, 5, "100.0000", "500.00", 1, false);
        today(today.plusDays(10));
        return inv;
    }

    @Test
    void dunningNeedsOverdue409() throws Exception {
        fv615(buyer); // due in 14 days: not overdue
        String path = "/settlements/counterparties/" + buyer + "/dunning-letter?deadlineDays=7";
        MockHttpServletResponse r = download(path, seller, FINANCE);
        assertThat(r.getStatus()).isEqualTo(409);
        assertThat(r.getContentAsString()).contains("SETTLEMENT_NOTHING_OVERDUE");
        assertThat(auditActions()).doesNotContain("DUNNING_LETTER_GENERATED");
        // an unknown counterparty is 404, not 409
        assertThat(download("/settlements/counterparties/" + UUID.randomUUID() + "/dunning-letter", seller, FINANCE)
                .getStatus()).isEqualTo(404);
    }

    @Test
    void dunningWritesAudit() throws Exception {
        JsonNode inv = overdueInvoice();
        String path = "/settlements/counterparties/" + buyer + "/dunning-letter";
        MockHttpServletResponse r = download(path, seller, "SALES_MANAGER"); // default deadline 7 days
        assertPdfHeaders(r, "Wezwanie_Hurtownia_Baltyk_sp_z_o_o_%s.pdf".formatted(today.plusDays(10)));
        String t = text(r);
        assertThat(t).contains("WEZWANIE DO ZAP").contains(inv.get("number").asString()).contains("615,00")
                .contains("tj. do " + today.plusDays(17)).contains("w terminie 7 dni")
                .contains("na rachunek PL").doesNotContain("wskazany na fakturze");
        List<String> audit = jdbc.queryForList("SELECT details::text FROM finance_audit WHERE company_id = ?"
                + " AND action = 'DUNNING_LETTER_GENERATED'", String.class, seller);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst()).contains("Hurtownia Ba").contains("615.00").contains(inv.get("number").asString())
                .contains("\"deadlineDays\": 7");
        assertThat(jdbc.queryForObject("SELECT entity_type || ':' || entity_id FROM finance_audit WHERE company_id = ?"
                + " AND action = 'DUNNING_LETTER_GENERATED'", String.class, seller)).isEqualTo("COUNTERPARTY:" + buyer);
        // every letter is logged, also a repeated one with another deadline
        assertThat(download(path + "?deadlineDays=30", seller, FINANCE).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ? AND action ="
                + " 'DUNNING_LETTER_GENERATED'", Integer.class, seller)).isEqualTo(2);
    }

    @Test
    void dunningListsOnlyOverdueSalesInvoicesAndOnlyOperateRoles() throws Exception {
        JsonNode late = directInvoice(buyer, 5, "100.0000", "500.00", 1, false);
        JsonNode punctual = directInvoice(buyer, 5, "100.0000", "500.00", 30, false);
        today(today.plusDays(10));
        String path = "/settlements/counterparties/" + buyer + "/dunning-letter";
        String t = text(download(path, seller, FINANCE));
        assertThat(t).contains(late.get("number").asString()).doesNotContain(punctual.get("number").asString())
                .contains("Razem 615,00 zł");
        assertThat(download(path, seller, "WAREHOUSE_OPERATOR").getStatus()).isEqualTo(403);
        assertThat(download(path, seller, "PURCHASER").getStatus()).isEqualTo(403);
    }

    @Test
    void deadlineDaysOutOfRangeIs400() throws Exception {
        overdueInvoice();
        String path = "/settlements/counterparties/" + buyer + "/dunning-letter?deadlineDays=";
        for (String bad : new String[] {"0", "31", "-3", "abc"}) {
            assertThat(download(path + bad, seller, FINANCE).getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(download(path + "1", seller, FINANCE).getStatus()).isEqualTo(200);
        assertThat(download(path + "30", seller, FINANCE).getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ? AND action ="
                + " 'DUNNING_LETTER_GENERATED'", Integer.class, seller)).isEqualTo(2);
    }

    @Test
    void foreignPdfsAre404() throws Exception {
        String register = cashRegister("K1", today.minusDays(5), "1000.00");
        JsonNode kp = paid(cash("IN", register, "250.00", today));
        JsonNode report = body(send(post(BASE + "/cash-registers/{id}/reports", register),
                Map.of("periodTo", today.toString()), FINANCE));
        overdueInvoice();
        UUID other = UUID.randomUUID();
        assertThat(download("/payment-journal/" + kp.get("id").asString() + "/pdf", other, "COMPANY_ADMIN").getStatus())
                .isEqualTo(404);
        assertThat(download("/cash-reports/" + report.get("id").asString() + "/pdf", other, "COMPANY_ADMIN").getStatus())
                .isEqualTo(404);
        assertThat(download("/settlements/counterparties/" + buyer + "/dunning-letter", other, "COMPANY_ADMIN")
                .getStatus()).isEqualTo(404);
        assertThat(download("/payment-journal/" + UUID.randomUUID() + "/pdf", seller, "COMPANY_ADMIN").getStatus())
                .isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ? AND action ="
                + " 'DUNNING_LETTER_GENERATED'", Integer.class, seller)).isZero();
    }
}
