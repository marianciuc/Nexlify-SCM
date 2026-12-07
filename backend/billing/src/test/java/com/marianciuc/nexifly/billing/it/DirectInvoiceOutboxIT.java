package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEventSchema;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What issuing and cancelling a direct invoice writes to the outbox (WS-3 Task 5). */
class DirectInvoiceOutboxIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    private List<Map<String, Object>> rows(UUID orderId) {
        return jdbc.queryForList("""
                SELECT event_type, aggregate_type, message_key, tenant_id, payload::text AS payload
                FROM outbox_events WHERE aggregate_id = ? ORDER BY seq""", orderId);
    }

    @Test
    void issueAndCancelWriteOneEventEachAndNeverInvoiceIssued() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "10.0000", "100.00", "23");
        o.wz(l, 6, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        List<Map<String, Object>> afterIssue = rows(o.id);
        assertThat(afterIssue).hasSize(1);
        Map<String, Object> row = afterIssue.getFirst();
        assertThat(row.get("event_type")).isEqualTo("DirectInvoiceIssued");
        assertThat(row.get("aggregate_type")).isEqualTo("SalesOrder");
        assertThat(row.get("message_key")).isEqualTo(o.id.toString());
        assertThat(row.get("tenant_id").toString()).isEqualTo(seller.toString());
        JsonNode payload = json.readTree(row.get("payload").toString());
        assertThat(payload.get("eventType").asString()).isEqualTo("DirectInvoiceIssued");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceIssued", payload.get("payload"))).isEmpty();
        assertThat(payload.get("payload").get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(6);
        assertThat(payload.get("payload").get("invoiceId").asString()).isEqualTo(inv.get("id").asString());

        cancel(inv.get("id").asString()).andExpect(status().isOk());
        List<Map<String, Object>> all = rows(o.id);
        assertThat(all).extracting(r -> r.get("event_type")).containsExactlyInAnyOrder("DirectInvoiceIssued",
                "DirectInvoiceCancelled");
        JsonNode cancelled = json.readTree(all.stream().filter(r -> "DirectInvoiceCancelled".equals(r.get("event_type")))
                .findFirst().orElseThrow().get("payload").toString()).get("payload");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceCancelled", cancelled)).isEmpty();
        assertThat(cancelled.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(-6);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = 'InvoiceIssued' "
                + "AND tenant_id = ?", Integer.class, seller)).isZero();
    }

    @Test
    void proformaEventHasNullFaKindAndNoLines() throws Exception {
        Order o = new Order();
        o.status = "DRAFT";
        o.line("A", "szt.", 10, 10, "10.0000", "100.00", "23");
        o.publish();

        issue(o.id, "PROFORMA").andExpect(status().isCreated());

        JsonNode p = json.readTree(rows(o.id).getFirst().get("payload").toString()).get("payload");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceIssued", p)).isEmpty();
        assertThat(p.get("kind").asString()).isEqualTo("PROFORMA");
        assertThat(p.get("faKind").isNull()).isTrue();
        assertThat(p.get("salesOrderNumber").isNull()).isTrue();
        assertThat(p.get("lines")).isEmpty();
    }

    @Test
    void failedIssueWritesNoEvent() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.publish(); // nothing issued yet: nothing to invoice

        issue(o.id, "DIRECT").andExpect(status().isConflict());
        assertThat(rows(o.id)).isEmpty();
    }
}
