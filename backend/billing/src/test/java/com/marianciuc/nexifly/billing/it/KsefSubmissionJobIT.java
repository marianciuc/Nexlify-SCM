package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoicePdfRenderer;
import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefPdfRefresh;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissionProcessor;
import javax.sql.DataSource;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/**
 * The KSeF submission job with {@code billing.ksef.mode=fake} (WS-3 Task 12): decision 11 at issue, the state machine
 * run by hand ({@link KsefSubmissionProcessor#runOnce()}), events, UPO, cancel and manual retry. Failures are injected
 * by spying on the fake gateway.
 */
@TestPropertySource(properties = {"billing.ksef.mode=fake", "billing.ksef.allow-fake=true"})
@Import(KsefSubmissionJobIT.Wiring.class)
class KsefSubmissionJobIT extends KsefSubmissionItBase {

    /** The test's clock: the run budget is measured on it. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired MutableClock clock;
    @Autowired DataSource dataSource;

    static final String NUMBER = "\\d{10}-\\d{8}-[0-9A-F]{12}-[0-9A-F]{2}";

    @MockitoSpyBean KsefGateway gateway;
    @MockitoSpyBean KsefPdfRefresh pdf;
    @MockitoSpyBean DirectInvoicePdfRenderer directPdf;

    void rejectNextSend() {
        doThrow(new KsefRejectedException("KSEF_21405", 400, "Błąd weryfikacji pliku faktury",
                KsefRejectedException.Scope.INVOICE)).doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());
    }

    /** Issued, sent, and rejected by KSeF in one run; returns its view. */
    JsonNode rejected(Order o, String kind) throws Exception {
        JsonNode inv = "ADVANCE".equals(kind) ? body(advance(o.id, "1230.00").andExpect(status().isCreated()))
                : invoice(o);
        rejectNextSend();
        run();
        assertThat(ksefStatus(id(inv))).isEqualTo("REJECTED");
        return inv;
    }

    // ------------------------------------------------------------------------------------------ the happy path

    @Test
    void enabledCompanyInvoiceGoesPendingThenAcceptedWithNumberUpoAndEvent() throws Exception {
        enableKsef();
        JsonNode inv = invoice(issuedOrder(2));
        String id = id(inv);
        assertThat(inv.get("ksefStatus").asString()).isEqualTo("PENDING");
        assertThat(submission(id).get("state")).isEqualTo("QUEUED");
        assertThat(ksefEvents(id)).isEmpty(); // the issue status travels with DirectInvoiceIssued

        assertThat(run().sent()).isEqualTo(1);
        assertThat(ksefStatus(id)).isEqualTo("SENT");
        assertThat(submission(id).get("state")).isEqualTo("SENT");
        assertThat((String) invoiceRow(id).get("ksef_reference")).startsWith("FAKE-EE-");

        assertThat(run().polled()).isEqualTo(1);
        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_status")).isEqualTo("ACCEPTED");
        assertThat((String) row.get("ksef_number")).matches(NUMBER).startsWith("7122903451-");
        assertThat(row.get("ksef_accepted_at")).isNotNull();
        assertThat(submission(id).get("state")).isEqualTo("DONE");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
        JsonNode accepted = ksefEvents(id).getLast();
        assertThat(accepted.get("ksefNumber").asString()).isEqualTo(row.get("ksef_number"));
        assertThat(accepted.get("coveredByAdvances").isNull()).isTrue();

        JsonNode view = view(id);
        assertThat(view.get("ksefStatus").asString()).isEqualTo("ACCEPTED");
        assertThat(view.get("ksefNumber").asString()).isEqualTo(row.get("ksef_number"));
        assertThat(view.get("hasUpo").asBoolean()).isTrue();
        assertThat(view.get("actions").get("canRetryKsef").asBoolean()).isFalse();
        assertThat(view.get("actions").get("canCancel").asBoolean()).isFalse();

        // nothing due any more: the next run does one query and nothing else
        assertThat(run()).isEqualTo(new KsefSubmissionProcessor.Run(0, 0));
        assertThat(ksefEvents(id)).hasSize(2);
    }

    @Test
    void companyWithKsefOffGetsNotApplicable() throws Exception {
        JsonNode inv = invoice(issuedOrder(1));

        assertThat(inv.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(submission(id(inv))).isNull();
        run();
        assertThat(ksefStatus(id(inv))).isEqualTo("NOT_APPLICABLE");
    }

    @Test
    void buyerWithoutNipIsNotApplicableUnlessSendWithoutNip() throws Exception {
        enableKsef();
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(UUID.randomUUID(), "Jan Kowalski", null, "ul. Długa 1",
                "00-001", "Warszawa", "PL");
        UUID line = o.line("A", "szt.", 2, 2, "10.0000", "20.00", "23");
        o.wz(line, 1, TODAY).publish();
        JsonNode first = invoice(o);
        assertThat(first.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");

        settings("{\"sendWithoutNip\":true}");
        o.wz(line, 1, TODAY).publish();
        JsonNode second = invoice(o);

        assertThat(second.get("ksefStatus").asString()).isEqualTo("PENDING");
        run();
        run();
        assertThat(ksefStatus(id(second))).isEqualTo("ACCEPTED");
        assertThat(ksefStatus(id(first))).isEqualTo("NOT_APPLICABLE");
    }

    @Test
    void proformaIsNeverEnqueued() throws Exception {
        enableKsef();
        Order o = issuedOrder(1);
        JsonNode pro = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));

        assertThat(pro.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(submission(id(pro))).isNull();
    }

    @Test
    void invoicesIssuedWhileOffAreNotSentAfterEnabling() throws Exception {
        JsonNode inv = invoice(issuedOrder(1));
        enableKsef();

        run();

        assertThat(ksefStatus(id(inv))).isEqualTo("NOT_APPLICABLE");
        assertThat(submission(id(inv))).isNull();
        verify(gateway, never()).sendInvoice(any(), any(), any());
    }

    /**
     * The PDF stored before the acceptance says "waiting for a number"; the acceptance replaces it, in the same
     * transaction and with a single render, by one with the KSeF number (and QR code).
     */
    @Test
    void pdfIsReRenderedAfterAcceptance() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        pdfGet(id, seller, "SALES_MANAGER").andExpect(status().isOk());
        String before = pdfSha(id);
        assertThat(pdfText(id)).contains("KSeF: oczekuje na nadanie numeru").doesNotContain("Numer KSeF");
        run();
        verify(pdf, never()).afterAcceptance(any());

        run();

        verify(pdf, times(1)).afterAcceptance(argThat(i -> i.getId().toString().equals(id)
                && "ACCEPTED".equals(i.getKsefStatus().name()) && i.getKsefNumber() != null));
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        String number = (String) invoiceRow(id).get("ksef_number");
        assertThat(pdfSha(id)).isNotEqualTo(before);
        assertThat(pdfText(id)).contains("Numer KSeF: " + number).doesNotContain("oczekuje na nadanie numeru");
        verify(directPdf, times(2)).render(any()); // the lazy one and the acceptance's: no probe render
        run();
        verify(pdf, times(1)).afterAcceptance(any());
    }

    ResultActions pdfGet(String invoiceId, UUID company, String role) throws Exception {
        return mvc.perform(as(get(BASE + "/invoices/{id}/pdf", invoiceId), company, role)
                .accept(MediaType.APPLICATION_PDF));
    }

    /** The first page's text of the PDF the endpoint serves now. */
    String servedPdfText(String invoiceId) throws Exception {
        byte[] content = pdfGet(invoiceId, seller, "SALES_MANAGER").andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        return new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(content))
                .getTextFromPage(1);
    }

    String pdfSha(String invoiceId) {
        return jdbc.queryForObject("SELECT sha256 FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'PDF'",
                String.class, invoiceId);
    }

    String pdfText(String invoiceId) throws Exception {
        byte[] content = jdbc.queryForObject(
                "SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'PDF'", byte[].class,
                invoiceId);
        com.lowagie.text.pdf.PdfReader reader = new com.lowagie.text.pdf.PdfReader(content);
        return new com.lowagie.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1);
    }

    @Test
    void correctionOfAcceptedInvoiceIsSentWithOriginalNumber() throws Exception {
        enableKsef();
        JsonNode fv = invoice(issuedOrder(5));
        run();
        run();
        String original = (String) invoiceRow(id(fv)).get("ksef_number");
        String lineId = fv.get("lines").get(0).get("id").asString();

        JsonNode kor = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(fv)), seller,
                "COMPANY_FINANCE").contentType(MediaType.APPLICATION_JSON).content("""
                {"reason":"Zwrot towaru","lines":[{"invoiceLineId":"%s","quantity":"4"}]}""".formatted(lineId)))
                .andExpect(status().isCreated()));
        assertThat(kor.get("ksefStatus").asString()).isEqualTo("PENDING");
        byte[] stored = storedXml(id(kor));
        assertThat(new String(stored, StandardCharsets.UTF_8)).contains("<NrKSeFFaKorygowanej>" + original + "<");

        run();
        ArgumentCaptor<byte[]> sent = ArgumentCaptor.forClass(byte[].class);
        verify(gateway, times(2)).sendInvoice(any(), any(), sent.capture());
        assertThat(sent.getAllValues().getLast()).isEqualTo(stored);
        run();
        assertThat(ksefStatus(id(kor))).isEqualTo("ACCEPTED");
        assertThat((String) invoiceRow(id(kor)).get("ksef_number")).matches(NUMBER).isNotEqualTo(original);
    }

    // ------------------------------------------------------------------------------------------ summaries

    /** The list and the order's invoicing answer with the same error, XML flag and actions as the full view. */
    @Test
    void summariesCarryKsefErrorHasXmlAndTheActionsOfTheView() throws Exception {
        enableKsef();
        // accepted FV with a live correction (not cancellable), the correction (pending), a rejected FV, a pro forma
        Order withCorrection = issuedOrder(5);
        JsonNode fv = invoice(withCorrection);
        run();
        run();
        String lineId = fv.get("lines").get(0).get("id").asString();
        JsonNode kor = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(fv)), seller,
                "COMPANY_FINANCE").contentType(MediaType.APPLICATION_JSON).content("""
                {"reason":"Zwrot towaru","lines":[{"invoiceLineId":"%s","quantity":"4"}]}""".formatted(lineId)))
                .andExpect(status().isCreated()));
        run(); // the correction goes out first, so the one-shot rejection hits the next invoice
        JsonNode rej = rejected(issuedOrder(2), "DIRECT");
        JsonNode pro = body(issue(issuedOrder(1).id, "PROFORMA").andExpect(status().isCreated()));

        JsonNode page = body(mvc.perform(as(get(BASE + "/direct-invoices").param("size", "50"), seller, "SALES_MANAGER"))
                .andExpect(status().isOk()));
        assertThat(page.get("content").size()).isEqualTo(4);
        for (JsonNode row : page.get("content")) {
            JsonNode full = view(row.get("id").asString());
            assertThat(row.get("actions")).as(row.get("number").asString()).isEqualTo(full.get("actions"));
            assertThat(row.get("ksefErrorCode")).isEqualTo(full.get("ksefErrorCode"));
            assertThat(row.get("ksefErrorText")).isEqualTo(full.get("ksefErrorText"));
            assertThat(row.get("hasXml")).isEqualTo(full.get("hasXml"));
        }
        JsonNode rejRow = summaryOf(page.get("content"), id(rej));
        assertThat(rejRow.get("ksefErrorCode").asString()).isEqualTo("KSEF_21405");
        assertThat(rejRow.get("ksefErrorText").asString()).isEqualTo("Błąd weryfikacji pliku faktury");
        assertThat(rejRow.get("actions").get("canRetryKsef").asBoolean()).isTrue();
        assertThat(rejRow.get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(rejRow.get("hasXml").asBoolean()).isTrue();
        // an invoice with a live correction cannot be cancelled; it can be corrected again
        JsonNode fvRow = summaryOf(page.get("content"), id(fv));
        assertThat(fvRow.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(fvRow.get("actions").get("canCorrect").asBoolean()).isTrue();
        assertThat(summaryOf(page.get("content"), id(kor)).get("hasXml").asBoolean()).isTrue();
        // a pro forma has no FA(3) document, is cancellable and is never retried
        JsonNode proRow = summaryOf(page.get("content"), id(pro));
        assertThat(proRow.get("hasXml").asBoolean()).isFalse();
        assertThat(proRow.get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(proRow.get("actions").get("canRetryKsef").asBoolean()).isFalse();
        assertThat(view(id(pro)).get("hasXml").asBoolean()).isFalse();
        assertThat(view(id(fv)).get("hasXml").asBoolean()).isTrue();

        JsonNode invoicing = body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", withCorrection.id), seller,
                "SALES_MANAGER")).andExpect(status().isOk()));
        for (JsonNode row : invoicing.get("invoices")) {
            assertThat(row.get("actions")).isEqualTo(view(row.get("id").asString()).get("actions"));
        }

        // a role that only reads sees no action
        JsonNode readOnly = body(mvc.perform(as(get(BASE + "/direct-invoices").param("size", "50"), seller,
                "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk()));
        for (JsonNode row : readOnly.get("content")) {
            assertThat(row.get("actions").get("canRetryKsef").asBoolean()).isFalse();
            assertThat(row.get("actions").get("canCancel").asBoolean()).isFalse();
            assertThat(row.get("actions").get("canCorrect").asBoolean()).isFalse();
        }
    }

    private static JsonNode summaryOf(JsonNode rows, String id) {
        for (JsonNode row : rows) {
            if (id.equals(row.get("id").asString())) {
                return row;
            }
        }
        throw new AssertionError("no row " + id);
    }

    // ------------------------------------------------------------------------------------------ rejection, cancel

    @Test
    void cancelOfRejectedIsAllowedAndNumberNotReused() throws Exception {
        enableKsef();
        Order o = issuedOrder(2);
        JsonNode inv = rejected(o, "DIRECT");
        String id = id(inv);
        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_error_code")).isEqualTo("KSEF_21405");
        assertThat(row.get("ksef_error_text")).isEqualTo("Błąd weryfikacji pliku faktury");
        assertThat(submission(id).get("state")).isEqualTo("FAILED");
        assertThat(ksefStatuses(id)).containsExactly("REJECTED");
        assertThat(ksefEvents(id).getFirst().get("errorCode").asString()).isEqualTo("KSEF_21405");
        JsonNode view = view(id);
        assertThat(view.get("ksefErrorCode").asString()).isEqualTo("KSEF_21405");
        assertThat(view.get("actions").get("canRetryKsef").asBoolean()).isTrue();
        assertThat(view.get("actions").get("canCancel").asBoolean()).isTrue();

        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(submission(id)).isNull(); // never sent again
        run();
        verify(gateway, times(1)).sendInvoice(any(), any(), any());
        JsonNode next = invoice(o);
        assertThat(next.get("number").asString()).isEqualTo("FV/" + period() + "/00002");
        assertThat(next.get("ksefStatus").asString()).isEqualTo("PENDING");
    }

    @Test
    void cancelWhilePendingOrSentIs409InProgressAndAcceptedNeedsACorrection() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        cancel(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
        run();
        assertThat(ksefStatus(id)).isEqualTo("SENT");
        cancel(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
        run();
        cancel(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"));
        assertThat(invoiceRow(id).get("status")).isEqualTo("ISSUED");
    }

    @Test
    void retryOnlyForRejected409Otherwise() throws Exception {
        enableKsef();
        JsonNode pending = invoice(issuedOrder(1));
        retry(id(pending)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_RETRY_NOT_ALLOWED"));
        JsonNode notApplicable = body(issue(issuedOrder(1).id, "PROFORMA").andExpect(status().isCreated()));
        retry(id(notApplicable)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("KSEF_RETRY_NOT_ALLOWED"));
        run();
        run();
        retry(id(pending)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_RETRY_NOT_ALLOWED"));

        String id = id(rejected(issuedOrder(1), "DIRECT"));
        retry(id).andExpect(status().isOk())
                .andExpect(jsonPath("$.ksefStatus").value("PENDING"))
                .andExpect(jsonPath("$.ksefErrorCode").doesNotExist())
                .andExpect(jsonPath("$.actions.canRetryKsef").value(false));
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("QUEUED");
        assertThat(sub.get("attempts")).isEqualTo(0);
        assertThat(sub.get("first_attempt_at")).isNull();
        assertThat(sub.get("last_error_code")).isNull();
        assertThat(ksefStatuses(id)).containsExactly("REJECTED", "PENDING");
        retry(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_RETRY_NOT_ALLOWED"));
        run();
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");

        // a cancelled rejected invoice is not sent again
        String gone = id(rejected(issuedOrder(1), "DIRECT"));
        cancel(gone).andExpect(status().isOk());
        retry(gone).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("KSEF_RETRY_NOT_ALLOWED"));
        // another company's invoice does not exist for this one
        mvc.perform(as(post(BASE + "/direct-invoices/{id}/ksef/retry", id), UUID.randomUUID(), "SALES_MANAGER"))
                .andExpect(status().isNotFound());
    }

    @Test
    void retryResendsTheStoredXml() throws Exception {
        enableKsef();
        String id = id(rejected(issuedOrder(3), "DIRECT"));
        byte[] stored = storedXml(id);
        String number = (String) invoiceRow(id).get("number");

        retry(id).andExpect(status().isOk());
        run();
        run();

        ArgumentCaptor<byte[]> sent = ArgumentCaptor.forClass(byte[].class);
        verify(gateway, times(2)).sendInvoice(any(), any(), sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(b -> assertThat(b).isEqualTo(stored));
        assertThat(storedXml(id)).isEqualTo(stored);
        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("number")).isEqualTo(number);
        assertThat(row.get("ksef_status")).isEqualTo("ACCEPTED");
        assertThat(row.get("ksef_error_code")).isNull();
        assertThat(ksefStatuses(id)).containsExactly("REJECTED", "PENDING", "SENT", "ACCEPTED");
    }

    @Test
    void upoEndpointServesTheStoredUpo() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        upo(id, seller).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("INVOICE_UPO_NOT_AVAILABLE"));
        run();
        run();
        byte[] stored = jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid "
                + "AND doc_kind = 'UPO'", byte[].class, id);

        byte[] served = upo(id, seller).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_XML))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(served).isEqualTo(stored);
        assertThat(new String(served, StandardCharsets.UTF_8))
                .contains("<NumerKSeFDokumentu>" + invoiceRow(id).get("ksef_number") + "<");
        upo(id, UUID.randomUUID()).andExpect(status().isNotFound());
        mvc.perform(as(get(BASE + "/invoices/{id}/upo", id), seller, "WAREHOUSE_SUPERVISOR"))
                .andExpect(status().isOk());
    }

    // ------------------------------------------------------------------------------------------ failures

    @Test
    void transientSendFailureBacksOffAndAContextRefusalNeverRejects() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        doThrow(new KsefTransientException("KSEF_RATE_LIMITED", java.time.Duration.ofMinutes(5)))
                .doThrow(new KsefRejectedException("KSEF_HTTP_403", 403, "Brak uprawnień"))
                .doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());

        run();
        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("QUEUED");
        assertThat(sub.get("attempts")).isEqualTo(1);
        assertThat(sub.get("last_error_code")).isEqualTo("KSEF_RATE_LIMITED");
        assertThat(((java.sql.Timestamp) sub.get("next_attempt_at")).toInstant())
                .isAfterOrEqualTo(((java.sql.Timestamp) sub.get("first_attempt_at")).toInstant().plusSeconds(299));
        assertThat(run().sent()).isZero(); // not due yet
        due(id);
        run();
        assertThat(submission(id).get("last_error_code")).isEqualTo("KSEF_HTTP_403");
        assertThat(ksefStatus(id)).isEqualTo("PENDING");
        due(id);
        run();
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
    }

    @Test
    void signInFailureBacksOffTheWholeBatchAndAGoneSessionIsReopened() throws Exception {
        enableKsef();
        String[] ids = twoInvoices();
        String first = ids[0];
        String second = ids[1];
        doThrow(new KsefTransientException("KSEF_NETWORK", null)).doCallRealMethod().when(gateway).authenticate(any());

        run();
        assertThat(submission(first).get("attempts")).isEqualTo(1);
        assertThat(submission(second).get("attempts")).isEqualTo(1);
        assertThat(submission(second).get("last_error_code")).isEqualTo("KSEF_NETWORK");

        due(first);
        due(second);
        doThrow(new KsefRejectedException("KSEF_SESSION_GONE", 404, "", KsefRejectedException.Scope.CONTEXT))
                .doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());
        assertThat(run().sent()).isEqualTo(2);
        verify(gateway, times(2)).openSession(any());
        // sent in issue order, both in the reopened session
        assertThat(submission(first).get("session_ref")).isEqualTo(submission(second).get("session_ref"));
        assertThat((java.sql.Timestamp) submission(first).get("updated_at"))
                .isBeforeOrEqualTo((java.sql.Timestamp) submission(second).get("updated_at"));
    }

    @Test
    void statusesProcessingRetryableAndDuplicateWithoutOriginal() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        run();
        doReturn(new InvoiceStatus(150, "Trwa przetwarzanie", null, null, List.of()))
                .doReturn(new InvoiceStatus(440, "Duplikat faktury", null, null, List.of()))
                .doReturn(new InvoiceStatus(550, "Operacja anulowana", null, null, List.of()))
                .doCallRealMethod().when(gateway).status(any(), any(), any());

        run();
        assertThat(submission(id).get("state")).isEqualTo("SENT");
        assertThat(submission(id).get("attempts")).isEqualTo(1);
        due(id);
        run();
        assertThat(submission(id).get("state")).isEqualTo("SENT");
        assertThat(submission(id).get("last_error_code")).isEqualTo("KSEF_440");
        due(id);
        run(); // 550: back to the queue
        assertThat(submission(id).get("state")).isEqualTo("QUEUED");
        assertThat(submission(id).get("status_retries")).isEqualTo(1);
        assertThat(ksefStatus(id)).isEqualTo("PENDING");
        due(id);
        run();
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "PENDING", "SENT", "ACCEPTED");
    }

    @Test
    void thirdRetryableStatusRejectsAndAFinalStatusStoresItsText() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        InvoiceStatus cancelled = new InvoiceStatus(550, "Operacja anulowana", null, null, List.of("Spróbuj ponownie"));
        doReturn(cancelled).when(gateway).status(any(), any(), any());
        for (int i = 0; i < 3; i++) {
            due(id);
            run(); // send
            due(id);
            run(); // 550
        }
        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(invoiceRow(id).get("ksef_error_code")).isEqualTo("KSEF_550");
        assertThat(invoiceRow(id).get("ksef_error_text")).isEqualTo("Operacja anulowana; Spróbuj ponownie");

        String other = id(invoice(issuedOrder(1)));
        run();
        doReturn(new InvoiceStatus(450, "Błąd weryfikacji semantyki dokumentu faktury", null, null,
                List.of("Brak elementu RodzajFaktury\u0007"))).when(gateway).status(any(), any(), any());
        run();
        assertThat(invoiceRow(other).get("ksef_error_code")).isEqualTo("KSEF_450");
        assertThat(invoiceRow(other).get("ksef_error_text"))
                .isEqualTo("Błąd weryfikacji semantyki dokumentu faktury; Brak elementu RodzajFaktury");
    }

    @Test
    void missingUpoIsAskedAgainAndTheInvoiceStaysAccepted() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        doReturn(Optional.empty()).doCallRealMethod().when(gateway).upo(any(), any(), any());
        run();
        run();
        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(submission(id).get("state")).isEqualTo("UPO_PENDING");
        assertThat(view(id).get("hasUpo").asBoolean()).isFalse();

        due(id);
        run();
        assertThat(submission(id).get("state")).isEqualTo("DONE");
        assertThat(view(id).get("hasUpo").asBoolean()).isTrue();
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
    }

    @Test
    void tamperedStoredXmlIsRejectedNeverRebuilt() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        jdbc.update("UPDATE invoices SET xml_sha256 = ? WHERE id = ?::uuid", "0".repeat(64), id);

        run();

        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(invoiceRow(id).get("ksef_error_code")).isEqualTo("KSEF_XML_MISMATCH");
        verify(gateway, never()).sendInvoice(any(), any(), any());
    }

    @Test
    void credentialsChangedDuringTheRunStopTheCompanysBatch() throws Exception {
        enableKsef();
        String[] ids = twoInvoices();
        String first = ids[0];
        String second = ids[1];
        org.mockito.Mockito.doAnswer(call -> {
            jdbc.update("UPDATE ksef_settings SET certificate_fingerprint = ? WHERE company_id = ?", "f".repeat(64),
                    seller);
            return call.callRealMethod();
        }).doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());

        assertThat(run().sent()).isEqualTo(1);

        assertThat(ksefStatus(first)).isEqualTo("SENT");
        assertThat(ksefStatus(second)).isEqualTo("PENDING");
        assertThat(submission(second).get("attempts")).isEqualTo(0); // not tried: the next run continues
    }

    // ------------------------------------------------------------------------------------------ advances (A, B)

    @Test
    void rejectedAdvanceAnnouncesTheCoverageAndRetryOfAReplacedOneIs422() throws Exception {
        enableKsef();
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        String advance = id(rejected(o, "ADVANCE"));
        JsonNode rejectedEvent = ksefEvents(advance).getLast();
        assertThat(rejectedEvent.get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(rejectedEvent.get("coveredByAdvances").asBoolean()).isFalse();

        // retried: it counts again, the order is covered again
        retry(advance).andExpect(status().isOk());
        assertThat(ksefEvents(advance).getLast().get("coveredByAdvances").asBoolean()).isTrue();
        assertThat(ksefEvents(advance).getLast().get("ksefStatus").asString()).isEqualTo("PENDING");

        // rejected again, replaced by a new advance: the old one may not count again
        due(advance);
        rejectNextSend();
        run();
        assertThat(ksefStatus(advance)).isEqualTo("REJECTED");
        // no replacement beside a rejected advance (review follow-up N2)
        advance(o.id, "1230.00").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        // defensive: a replacement issued before that rule (simulated by moving the rejected one out of the way)
        jdbc.update("UPDATE invoices SET status = 'CANCELLED' WHERE id = ?::uuid", advance);
        advance(o.id, "1230.00").andExpect(status().isCreated());
        jdbc.update("UPDATE invoices SET status = 'ISSUED' WHERE id = ?::uuid", advance);
        retry(advance).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        assertThat(ksefStatus(advance)).isEqualTo("REJECTED");
    }

    /** Review F1 (scenario B): a rejected advance blocks the final invoice; sent again, the final invoice settles it. */
    @Test
    void rejectedAdvanceBlocksTheFinalInvoiceUntilSentAgain() throws Exception {
        enableKsef();
        Order o = issuedOrder(10); // 100.00 net, 123.00 gross, all issued
        String advance = id(body(advance(o.id, "30.00").andExpect(status().isCreated())));
        rejectNextSend();
        run();
        assertThat(ksefStatus(advance)).isEqualTo("REJECTED");

        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        assertThat(sequence("FV")).isZero();

        retry(advance).andExpect(status().isOk());
        run();
        run();
        assertThat(ksefStatus(advance)).isEqualTo("ACCEPTED");
        JsonNode roz = invoice(o);
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("advanceDeductedGross").asString()).isEqualTo("30.00");
        assertThat(roz.get("gross").asString()).isEqualTo("93.00");
    }

    /**
     * Review F1: a rejected advance may not be sent again once a VAT invoice took its place (data from before the
     * fix: the VAT invoice was issued while the advance was rejected), nor once a replacement advance did.
     * Defensive: it builds a state the API can no longer produce (a VAT invoice or a new advance is refused while an
     * advance of the order is REJECTED, review F1(a) and follow-up N2); statuses are flipped by SQL to show that the
     * retry still respects the cap on such data.
     */
    @Test
    void retryOfARejectedAdvanceAfterAVatInvoiceConsumedTheRoomIs422() throws Exception {
        enableKsef();
        Order o = issuedOrder(10);
        String advance = id(body(advance(o.id, "30.00").andExpect(status().isCreated())));
        rejectNextSend();
        run();
        assertThat(ksefStatus(advance)).isEqualTo("REJECTED");
        jdbc.update("UPDATE invoices SET status = 'CANCELLED' WHERE id = ?::uuid", advance);
        assertThat(invoice(o).get("faKind").asString()).isEqualTo("VAT"); // 123.00, the whole order
        jdbc.update("UPDATE invoices SET status = 'ISSUED' WHERE id = ?::uuid", advance);

        retry(advance).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        assertThat(ksefStatus(advance)).isEqualTo("REJECTED");
        assertThat(ksefEvents(advance)).extracting(p -> p.get("ksefStatus").asString()).containsExactly("REJECTED");
    }

    // ------------------------------------------------------------------------------------------ fix round 1

    static DomainException inventoryDown() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
    }

    Order advanceOrder() {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        return o.publish();
    }

    long version(String invoiceId) {
        return ((Number) submission(invoiceId).get("version")).longValue();
    }

    /** Inventory down when KSeF refuses an advance at sending: not recorded, backed off, not sent again meanwhile. */
    @Test
    void sendRefusalOfAnAdvanceWaitsForInventoryAndIsBackedOff() throws Exception {
        enableKsef();
        Order o = advanceOrder();
        String id = id(body(advance(o.id, "1230.00").andExpect(status().isCreated())));
        doThrow(inventoryDown()).when(inventory).fetch(seller, o.id);
        rejectNextSend();

        run();

        Map<String, Object> sub = submission(id);
        assertThat(sub.get("state")).isEqualTo("QUEUED");
        assertThat(sub.get("attempts")).isEqualTo(1);
        assertThat(sub.get("last_error_code")).isEqualTo("KSEF_OUTCOME_NOT_RECORDED");
        assertThat(((java.sql.Timestamp) sub.get("next_attempt_at")).toInstant()).isAfter(clock.instant());
        assertThat(ksefStatus(id)).isEqualTo("PENDING");
        assertThat(ksefEvents(id)).isEmpty();
        assertThat(run().sent()).isZero(); // not due: KSeF is not asked again every 30 s
        verify(gateway, times(1)).sendInvoice(any(), any(), any());

        o.publish(); // inventory back
        due(id);
        rejectNextSend();
        run();
        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(ksefEvents(id).getLast().get("coveredByAdvances").asBoolean()).isFalse();
    }

    /** Inventory down when a status poll refuses an advance: the submission stays SENT and is polled, never resent. */
    @Test
    void statusRefusalOfAnAdvanceWaitsForInventoryWithoutResending() throws Exception {
        enableKsef();
        Order o = advanceOrder();
        String id = id(body(advance(o.id, "1230.00").andExpect(status().isCreated())));
        run();
        doReturn(new InvoiceStatus(450, "Błąd weryfikacji semantyki dokumentu faktury", null, null, List.of()))
                .when(gateway).status(any(), any(), any());
        doThrow(inventoryDown()).when(inventory).fetch(seller, o.id);

        run();
        assertThat(submission(id).get("state")).isEqualTo("SENT");
        assertThat(submission(id).get("last_error_code")).isEqualTo("KSEF_OUTCOME_NOT_RECORDED");
        assertThat(ksefStatus(id)).isEqualTo("SENT");
        assertThat(run().polled()).isZero(); // backed off

        o.publish();
        due(id);
        run();
        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(invoiceRow(id).get("ksef_error_code")).isEqualTo("KSEF_450");
        verify(gateway, times(1)).sendInvoice(any(), any(), any());
        assertThat(ksefStatuses(id)).containsExactly("SENT", "REJECTED");
    }

    /** The job records an outcome under the order lock issue/cancel/retry take: it waits for a user's change. */
    @Test
    void outcomeIsRecordedUnderTheOrderLock() throws Exception {
        enableKsef();
        Order o = advanceOrder();
        String id = id(body(advance(o.id, "1230.00").andExpect(status().isCreated())));
        run();
        doReturn(new InvoiceStatus(450, "Odrzucona", null, null, List.of())).when(gateway).status(any(), any(), any());

        try (java.sql.Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try (java.sql.PreparedStatement ps = c.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtextextended('direct-invoice:' || ?, 0))")) {
                ps.setString(1, o.id.toString());
                ps.execute();
            }
            java.util.concurrent.CompletableFuture<KsefSubmissionProcessor.Run> job =
                    java.util.concurrent.CompletableFuture.supplyAsync(this::run);
            Thread.sleep(700);
            assertThat(job).isNotDone();
            assertThat(ksefStatus(id)).isEqualTo("SENT");
            c.commit(); // the user's transaction ends
            assertThat(job.get(10, java.util.concurrent.TimeUnit.SECONDS).polled()).isEqualTo(1);
        }
        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(ksefEvents(id).getLast().get("coveredByAdvances").asBoolean()).isFalse();
    }

    /** Decision 13: 24 h of a CONTEXT refusal is KSEF_UNREACHABLE, the last error in the text. */
    @Test
    void givingUpIsAlwaysUnreachableWithTheLastErrorInTheText() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        doThrow(new KsefRejectedException("KSEF_HTTP_403", 403, "Brak uprawnień")).when(gateway)
                .sendInvoice(any(), any(), any());
        run();
        jdbc.update("UPDATE ksef_submissions SET first_attempt_at = first_attempt_at - interval '25 hours', "
                + "next_attempt_at = ? WHERE invoice_id = ?::uuid", dueNow(), id);

        run();

        Map<String, Object> row = invoiceRow(id);
        assertThat(row.get("ksef_status")).isEqualTo("REJECTED");
        assertThat(row.get("ksef_error_code")).isEqualTo("KSEF_UNREACHABLE");
        assertThat((String) row.get("ksef_error_text")).startsWith("KSeF could not be reached for 24 h; last error: "
                + "KSEF_HTTP_403 (Brak uprawnień)").contains("check the KSeF settings");
        cancel(id).andExpect(status().isOk()); // not held by KSeF: cancellable
    }

    /** Item 8: KSeF answered "duplicate" and never named the original: a copy exists there, so only retry. */
    @Test
    void duplicateUnresolvedIsNotCancellableOnlyRetried() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        run();
        doReturn(new InvoiceStatus(440, "Duplikat faktury", null, null, List.of())).when(gateway)
                .status(any(), any(), any());
        run();
        jdbc.update("UPDATE ksef_submissions SET first_attempt_at = first_attempt_at - interval '25 hours', "
                + "next_attempt_at = ? WHERE invoice_id = ?::uuid", dueNow(), id);
        run();
        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(invoiceRow(id).get("ksef_error_code")).isEqualTo("KSEF_DUPLICATE_UNRESOLVED");

        JsonNode view = view(id);
        assertThat(view.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(view.get("actions").get("canRetryKsef").asBoolean()).isTrue();
        cancel(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"));
        retry(id).andExpect(status().isOk());
    }

    /** The safety property: an outcome is recorded only on the version it was read with. */
    @Test
    void outcomeOfASubmissionChangedDuringTheCallIsNotRecorded() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        run();
        long before = version(id);
        Map<String, Object> sent = submission(id);
        doAnswer(call -> {
            jdbc.update("UPDATE ksef_submissions SET version = version + 1 WHERE invoice_id = ?::uuid", id);
            return call.callRealMethod();
        }).when(gateway).status(any(), any(), any());

        run();

        Map<String, Object> after = submission(id);
        assertThat(version(id)).isEqualTo(before + 1);
        assertThat(after.get("state")).isEqualTo("SENT");
        assertThat(after.get("attempts")).isEqualTo(sent.get("attempts"));
        assertThat(after.get("next_attempt_at")).isEqualTo(sent.get("next_attempt_at"));
        assertThat(after.get("last_error_code")).isNull();
        assertThat(ksefStatus(id)).isEqualTo("SENT");
        assertThat(ksefStatuses(id)).containsExactly("SENT");
        verify(pdf, never()).afterAcceptance(any());
    }

    @Test
    void submissionDeletedDuringTheCallIsLeftAlone() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        run();
        doAnswer(call -> {
            jdbc.update("DELETE FROM ksef_submissions WHERE invoice_id = ?::uuid", id);
            return call.callRealMethod();
        }).when(gateway).status(any(), any(), any());

        assertThat(run().polled()).isEqualTo(1); // no exception escapes

        assertThat(submission(id)).isNull();
        assertThat(ksefStatus(id)).isEqualTo("SENT");
        assertThat(ksefStatuses(id)).containsExactly("SENT");
        verify(pdf, never()).afterAcceptance(any());
    }

    /** The run budget is on the injected clock: after it no new work starts, the rest waits for the next run. */
    @Test
    void runStopsTakingNewWorkAfterItsBudget() throws Exception {
        enableKsef();
        String[] ids = twoInvoices();
        doAnswer(call -> {
            clock.advance(java.time.Duration.ofMinutes(9));
            return call.callRealMethod();
        }).doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());

        assertThat(run().sent()).isEqualTo(1);

        assertThat(ksefStatus(ids[0])).isEqualTo("SENT");
        assertThat(ksefStatus(ids[1])).isEqualTo("PENDING");
        assertThat(submission(ids[1]).get("attempts")).isEqualTo(0);
        assertThat(run().sent()).isEqualTo(1);
        assertThat(ksefStatus(ids[1])).isEqualTo("SENT");
    }

    /** A DomainException while sending (credentials, session) backs off and keeps the issue order for the rest. */
    @Test
    void domainFailureWhileSendingBacksOffAndKeepsIssueOrder() throws Exception {
        enableKsef();
        String[] ids = twoInvoices();
        doThrow(new DomainException("KSEF_CREDENTIALS_UNREADABLE", HttpStatus.CONFLICT, "unreadable"))
                .doCallRealMethod().when(gateway).sendInvoice(any(), any(), any());

        assertThat(run().sent()).isZero();

        Map<String, Object> first = submission(ids[0]);
        Map<String, Object> second = submission(ids[1]);
        assertThat(first.get("attempts")).isEqualTo(1);
        assertThat(first.get("last_error_code")).isEqualTo("KSEF_CREDENTIALS_UNREADABLE");
        assertThat(((java.sql.Timestamp) first.get("next_attempt_at")).toInstant()).isAfter(clock.instant());
        assertThat(second.get("attempts")).isEqualTo(0);
        assertThat(second.get("next_attempt_at")).isEqualTo(first.get("next_attempt_at")); // #2 never overtakes #1
        assertThat(run().sent()).isZero();
    }

    /** An outcome that cannot be recorded is a WARN with the submission id; past the give-up window an ERROR. */
    @Test
    void unrecordedOutcomeIsAWarnWithTheSubmissionIdAndAnErrorPastTheGiveUpWindow() throws Exception {
        enableKsef();
        Order o = advanceOrder();
        String id = id(body(advance(o.id, "1230.00").andExpect(status().isCreated())));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(KsefSubmissionProcessor.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            doThrow(inventoryDown()).when(inventory).fetch(seller, o.id);
            rejectNextSend();
            run();
            String submissionId = submission(id).get("id").toString();
            assertThat(logs.list).anySatisfy(e -> {
                assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(e.getFormattedMessage()).contains(submissionId, "not recorded");
            });
            assertThat(logs.list).noneMatch(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR);

            clock.advance(java.time.Duration.ofHours(25));
            due(id);
            rejectNextSend();
            run();
            assertThat(logs.list).anySatisfy(e -> {
                assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
                assertThat(e.getFormattedMessage()).contains(submissionId);
            });
        } finally {
            logger.detachAppender(logs);
        }
    }

    /** After a sign-in failure the whole due queue of the company waits as long as its slowest document. */
    @Test
    void signInFailureHoldsTheWholeQueueUntilTheLatestRetryTime() throws Exception {
        enableKsef();
        String[] ids = twoInvoices();
        jdbc.update("UPDATE ksef_submissions SET attempts = 3 WHERE invoice_id = ?::uuid", ids[1]);
        doThrow(new KsefTransientException("KSEF_NETWORK", null)).doCallRealMethod().when(gateway).authenticate(any());

        run();

        java.sql.Timestamp first = (java.sql.Timestamp) submission(ids[0]).get("next_attempt_at");
        java.sql.Timestamp second = (java.sql.Timestamp) submission(ids[1]).get("next_attempt_at");
        assertThat(submission(ids[0]).get("attempts")).isEqualTo(1); // its own pause alone would be 1 minute
        assertThat(submission(ids[1]).get("attempts")).isEqualTo(4); // 8 minutes
        assertThat(first).isEqualTo(second);
        assertThat(first.toInstant()).isAfter(clock.instant().plusSeconds(7 * 60));
        assertThat(run().sent()).isZero();
    }

    /** A PDF stored while KSeF had not answered is drawn again once it has rejected the invoice. */
    @Test
    void pdfStoredWhilePendingShowsTheRejectionOnTheNextGet() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        assertThat(servedPdfText(id)).contains("KSeF: oczekuje na nadanie numeru");
        String before = pdfSha(id);
        rejectNextSend();

        run();

        assertThat(ksefStatus(id)).isEqualTo("REJECTED");
        assertThat(servedPdfText(id)).contains("KSeF: odrzucona (KSEF_21405)").doesNotContain("oczekuje");
        assertThat(pdfSha(id)).isNotEqualTo(before);
    }

    /** A refresh that fails after the commit leaves the acceptance recorded; the next GET draws the PDF with the number. */
    @Test
    void failedRefreshKeepsTheAcceptanceAndTheNextGetHealsThePdf() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        assertThat(servedPdfText(id)).contains("oczekuje na nadanie numeru");
        run();
        doThrow(new IllegalStateException("render failed")).doCallRealMethod().when(directPdf).render(any());

        run();

        assertThat(ksefStatus(id)).isEqualTo("ACCEPTED");
        assertThat(submission(id).get("state")).isEqualTo("DONE");
        assertThat(ksefStatuses(id)).containsExactly("SENT", "ACCEPTED");
        assertThat(pdfText(id)).contains("oczekuje na nadanie numeru"); // the refresh failed: still the old one
        String number = (String) invoiceRow(id).get("ksef_number");
        assertThat(servedPdfText(id)).contains("Numer KSeF: " + number);
    }

    /** A stored PDF whose marker equals the invoice's state is served as it is, without a render. */
    @Test
    void pdfWithAMatchingMarkerIsNotDrawnAgain() throws Exception {
        enableKsef();
        String id = id(invoice(issuedOrder(1)));
        servedPdfText(id);
        String sha = pdfSha(id);

        servedPdfText(id);
        servedPdfText(id);

        assertThat(pdfSha(id)).isEqualTo(sha);
        verify(directPdf, times(1)).render(any());
    }

    /** The PDF of a direct invoice needs what its XML needs: the READ roles, the issuer's company. */
    @Test
    void pdfOfADirectInvoiceHasTheRoleAndCompanyRulesOfTheXml() throws Exception {
        String id = id(invoice(issuedOrder(1)));
        for (String role : List.of("COMPANY_ADMIN", "SALES_MANAGER", "COMPANY_FINANCE", "WAREHOUSE_SUPERVISOR")) {
            pdfGet(id, seller, role).andExpect(status().isOk());
        }
        for (String role : List.of("WAREHOUSE_OPERATOR", "COMPANY_VIEWER")) {
            int xmlStatus = mvc.perform(as(get(BASE + "/invoices/{id}/xml", id), seller, role)).andReturn().getResponse()
                    .getStatus();
            assertThat(xmlStatus).isEqualTo(403);
            pdfGet(id, seller, role).andExpect(status().is(xmlStatus));
        }
        pdfGet(id, UUID.randomUUID(), "COMPANY_ADMIN").andExpect(status().isNotFound());
    }

    /** Two DIRECT invoices of one order (one WZ each), issued in this order. */
    String[] twoInvoices() throws Exception {
        Order o = new Order();
        UUID line = o.line("A", "szt.", 2, 2, "10.0000", "20.00", "23");
        o.wz(line, 1, TODAY).publish();
        String first = id(invoice(o));
        o.wz(line, 1, TODAY).publish();
        return new String[] {first, id(invoice(o))};
    }

    /** Due now on the test's clock (it stands still; the database's now() runs ahead of it). */
    void due(String invoiceId) {
        jdbc.update("UPDATE ksef_submissions SET next_attempt_at = ? WHERE invoice_id = ?::uuid", dueNow(), invoiceId);
    }

    java.sql.Timestamp dueNow() {
        return java.sql.Timestamp.from(clock.instant().minusSeconds(1));
    }

}
