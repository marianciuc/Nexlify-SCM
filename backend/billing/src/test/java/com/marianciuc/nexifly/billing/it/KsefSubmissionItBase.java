package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEventSchema;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissionProcessor;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Helpers of the KSeF submission ITs: KSeF switched on for the test's seller, the job run by hand, the events. */
abstract class KsefSubmissionItBase extends DirectInvoiceItBase {

    static final String MASTER_KEY = KsefSettingsIT.randomKey();
    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    @DynamicPropertySource
    static void masterKey(DynamicPropertyRegistry r) {
        r.add("billing.ksef.master-key", () -> MASTER_KEY);
    }

    @Autowired KsefSubmissionProcessor processor;

    /** Unfinished submissions of earlier tests (other sellers) would take this test's scripted failures. */
    @BeforeEach
    void onlyThisTestsSubmissions() {
        jdbc.update("DELETE FROM ksef_submissions WHERE state IN ('QUEUED', 'SENT', 'UPO_PENDING')");
    }

    /** KSeF on for the seller with a random checksum-valid context NIP. */
    void enableKsef() throws Exception {
        settings("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\"" + TestNips.random()
                + "\"}");
    }

    void settings(String json) throws Exception {
        mvc.perform(as(put(BASE + "/ksef/settings"), seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON)
                .content(json)).andExpect(status().isOk());
    }

    KsefSubmissionProcessor.Run run() {
        return processor.runOnce();
    }

    /** A confirmed order of one line of {@code qty} at 10.00 net (23 %), all of it issued (WZ) today. */
    Order issuedOrder(int qty) {
        Order o = new Order();
        UUID line = o.line("A", "szt.", qty, qty, "10.0000", qty * 10 + ".00", "23");
        o.wz(line, qty, TODAY).publish();
        return o;
    }

    /** A DIRECT invoice of the whole order; returns its view. */
    JsonNode invoice(Order o) throws Exception {
        return body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
    }

    ResultActions advance(UUID orderId, String amountGross) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"%s\",\"paidAt\":\"%s\"}"
                        .formatted(orderId, amountGross, TODAY)));
    }

    ResultActions retry(String invoiceId) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/ksef/retry", invoiceId), seller, "SALES_MANAGER"));
    }

    ResultActions upo(String invoiceId, UUID company) throws Exception {
        return mvc.perform(as(get(BASE + "/invoices/{id}/upo", invoiceId), company, "SALES_MANAGER"));
    }

    JsonNode view(String invoiceId) throws Exception {
        return body(read(invoiceId).andExpect(status().isOk()));
    }

    Map<String, Object> invoiceRow(String invoiceId) {
        return jdbc.queryForMap("SELECT * FROM invoices WHERE id = ?::uuid", invoiceId);
    }

    String ksefStatus(String invoiceId) {
        return jdbc.queryForObject("SELECT ksef_status FROM invoices WHERE id = ?::uuid", String.class, invoiceId);
    }

    Map<String, Object> submission(String invoiceId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM ksef_submissions WHERE invoice_id = ?::uuid",
                invoiceId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    byte[] storedXml(String invoiceId) {
        return jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'",
                byte[].class, invoiceId);
    }

    /** Payloads of the invoice's {@code InvoiceKsefStatusChanged} events, oldest first, each checked against the schema. */
    List<JsonNode> ksefEvents(String invoiceId) throws Exception {
        List<String> rows = jdbc.queryForList("""
                SELECT payload::text FROM outbox_events WHERE event_type = 'InvoiceKsefStatusChanged'
                AND payload -> 'payload' ->> 'invoiceId' = ? ORDER BY seq""", String.class, invoiceId);
        List<JsonNode> out = new java.util.ArrayList<>();
        for (String r : rows) {
            JsonNode p = json.readTree(r).get("payload");
            assertThat(DirectInvoiceEventSchema.load().validate("InvoiceKsefStatusChanged", p)).isEmpty();
            out.add(p);
        }
        return out;
    }

    List<String> ksefStatuses(String invoiceId) throws Exception {
        return ksefEvents(invoiceId).stream().map(p -> p.get("ksefStatus").asString()).toList();
    }

    static String id(JsonNode view) {
        return view.get("id").asString();
    }
}
