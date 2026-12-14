package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code DirectInvoiceIssued} / {@code DirectInvoiceCancelled} keep {@code invoiced_base} and the invoicing status. */
@Tag("integration")
class InvoiceEventsListenerIT extends SalesIssueItBase {

    @Autowired
    InvoiceEventsListener listener;

    /** A confirmed order of one line of 10 pieces; returns {orderId, lineId}. */
    String[] orderOf10() throws Exception {
        String p = product("INV-" + UUID.randomUUID().toString().substring(0, 6), null);
        batch(p, 20, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        return new String[] {order, orderLines(order).getFirst()};
    }

    /** The full envelope Kafka carries. */
    void send(UUID eventId, String type, UUID forCompany, String order, String kind, boolean covered,
              String... deltas) {
        send(eventId, type, forCompany, order, kind, "VAT", covered, deltas);
    }

    void send(UUID eventId, String type, UUID forCompany, String order, String kind, String faKind, boolean covered,
              String... deltas) {
        sendGross(eventId, type, forCompany, order, kind, faKind, covered, "123.00", deltas);
    }

    /** As {@link #send} with the event's {@code gross.amount}. */
    void sendGross(UUID eventId, String type, UUID forCompany, String order, String kind, String faKind,
                   boolean covered, String gross, String... deltas) {
        String lines = deltas.length == 0 ? "" : String.join(",", List.of(deltas));
        listener.onMessage("""
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z","producer":"billing-service",
                 "aggregateType":"SalesOrder","aggregateId":"%s","payload":{"invoiceId":"%s","invoiceNumber":"FV/2026/12/00001",
                 "kind":"%s","faKind":"%s","companyId":"%s","salesOrderId":"%s","salesOrderNumber":"ZS/2026/12/0001",
                 "counterpartyId":"%s","issuedAt":"2026-12-07T10:00:00Z","cancelledAt":"2026-12-07T10:00:00Z",
                 "gross":{"amount":"%s","currency":"PLN"},"coveredByAdvances":%s,"lines":[%s]}}"""
                .formatted(eventId, type, order, UUID.randomUUID(), kind, faKind, forCompany, order, UUID.randomUUID(), gross,
                        covered, lines));
    }

    void issued(String order, String kind, boolean covered, String... deltas) {
        send(UUID.randomUUID(), "DirectInvoiceIssued", company, order, kind, covered, deltas);
    }

    static String delta(String line, int base) {
        return "{\"orderLineId\":\"%s\",\"baseQuantity\":%d}".formatted(line, base);
    }

    String invoiceStatus(String order) {
        return jdbc.queryForObject("SELECT invoice_status FROM sales_orders WHERE id = ?::uuid", String.class, order);
    }

    int invoicedBase(String line) {
        return jdbc.queryForObject("SELECT invoiced_base FROM sales_order_lines WHERE id = ?::uuid", Integer.class,
                line);
    }

    @Test
    void deltasMoveNotToPartiallyToInvoiced() throws Exception {
        String[] o = orderOf10();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");

        issued(o[0], "DIRECT", false, delta(o[1], 6));
        assertThat(invoicedBase(o[1])).isEqualTo(6);
        assertThat(invoiceStatus(o[0])).isEqualTo("PARTIALLY_INVOICED");

        issued(o[0], "DIRECT", false, delta(o[1], 4));
        assertThat(invoicedBase(o[1])).isEqualTo(10);
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");
    }

    @Test
    void proformaEventChangesNothing() throws Exception {
        String[] o = orderOf10();

        issued(o[0], "PROFORMA", false, delta(o[1], 10));

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
    }

    @Test
    void advanceCoverageMarksOrderInvoiced() throws Exception {
        String[] o = orderOf10();

        issued(o[0], "ADVANCE", true);

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                o[0])).isTrue();
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");
    }

    @Test
    void cancelledEventStepsBack() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "DIRECT", false, delta(o[1], 10));
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");

        send(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT", false, delta(o[1], -10));

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
    }

    @Test
    void correctionDeltaStepsInvoicedBackToPartially() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "DIRECT", false, delta(o[1], 10));
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");

        issued(o[0], "DIRECT_CORRECTION", false, delta(o[1], -4));

        assertThat(invoicedBase(o[1])).isEqualTo(6);
        assertThat(invoiceStatus(o[0])).isEqualTo("PARTIALLY_INVOICED");
    }

    @Test
    void closedOrderComparesWithIssued() throws Exception {
        String p = product("INV-C", null);
        batch(p, 20, "B1", null, "1.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        String l = orderLines(order).getFirst();
        postDraft(issued(order), 6);
        assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
        issued(order, "DIRECT", false, delta(l, 6));
        assertThat(invoiceStatus(order)).isEqualTo("PARTIALLY_INVOICED");

        verb(order, "close").andExpect(status().isOk()).andExpect(jsonPath("$.invoiceStatus").value("INVOICED"));

        assertThat(invoiceStatus(order)).isEqualTo("INVOICED");
    }

    @Test
    void duplicateEventAppliedOnce() throws Exception {
        String[] o = orderOf10();
        UUID eventId = UUID.randomUUID();

        send(eventId, "DirectInvoiceIssued", company, o[0], "DIRECT", false, delta(o[1], 6));
        send(eventId, "DirectInvoiceIssued", company, o[0], "DIRECT", false, delta(o[1], 6));

        assertThat(invoicedBase(o[1])).isEqualTo(6);
    }

    @Test
    void eventOfAnotherCompanyIsIgnored() throws Exception {
        String[] o = orderOf10();

        send(UUID.randomUUID(), "DirectInvoiceIssued", UUID.randomUUID(), o[0], "DIRECT", true, delta(o[1], 10));

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
    }

    @Test
    void unknownOrderLineIsSkippedWithoutException() throws Exception {
        String[] o = orderOf10();

        assertThatCode(() -> issued(o[0], "DIRECT", false, delta(UUID.randomUUID().toString(), 5), delta(o[1], 3)))
                .doesNotThrowAnyException();

        assertThat(invoicedBase(o[1])).isEqualTo(3);
        assertThatCode(() -> issued(UUID.randomUUID().toString(), "DIRECT", false, delta(o[1], 1)))
                .doesNotThrowAnyException();
        assertThat(invoicedBase(o[1])).isEqualTo(3);
    }

    @Test
    void otherEventTypesAndGarbageAreIgnored() throws Exception {
        String[] o = orderOf10();

        send(UUID.randomUUID(), "InvoiceIssued", company, o[0], "DIRECT", false, delta(o[1], 10));
        listener.onMessage("not json");

        assertThat(invoicedBase(o[1])).isZero();
    }

    @Test
    void orderViewShowsInvoicedBase() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "DIRECT", false, delta(o[1], 6));

        get(o[0], SALES).andExpect(status().isOk())
                .andExpect(jsonPath("$.invoiceStatus").value("PARTIALLY_INVOICED"))
                .andExpect(jsonPath("$.lines[0].invoicedBase").value(6));
    }

    @Test
    void cancelBeforeIssueNetsToZero() throws Exception {
        String[] o = orderOf10();

        send(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT", false, delta(o[1], -6));
        assertThat(invoicedBase(o[1])).isEqualTo(-6);
        issued(o[0], "DIRECT", false, delta(o[1], 6));

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
    }

    @Test
    void malformedPayloadsDoNotThrowAndChangeNothing() throws Exception {
        String[] o = orderOf10();

        assertThatCode(() -> issued(o[0], "DIRECT", false, delta("not-a-uuid", 5))).doesNotThrowAnyException();
        assertThatCode(() -> issued(o[0], "DIRECT", false,
                "{\"orderLineId\":\"%s\",\"baseQuantity\":\"six\"}".formatted(o[1]))).doesNotThrowAnyException();

        assertThat(invoicedBase(o[1])).isZero();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
    }

    @Test
    void directEventDoesNotClearAdvanceCoverage() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "ADVANCE", true);

        issued(o[0], "DIRECT", false, delta(o[1], 4));
        send(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT", false, delta(o[1], -4));

        assertThat(jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                o[0])).isTrue();
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");
    }

    @Test
    void advanceCorrectionKorZalSetsCoverageBothWays() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "ADVANCE", true);

        // a KOR_ZAL that lowers the advance: no longer covered
        send(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR_ZAL", false);
        assertThat(jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                o[0])).isFalse();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");

        // its cancellation restores the coverage
        send(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT_CORRECTION", "KOR_ZAL", true);
        assertThat(jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                o[0])).isTrue();
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");
    }

    @Test
    void korCorrectionIgnoresCoverageFlag() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "ADVANCE", true);

        send(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR", false);
        send(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT_CORRECTION", "KOR", false);

        assertThat(jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                o[0])).isTrue();
    }

    // ------------------------------------------------------------------------------------------ WS-3 Task 12

    /** {@code InvoiceKsefStatusChanged} as billing writes it (no lines); {@code covered} null, "true" or "false". */
    void ksef(UUID eventId, UUID forCompany, String order, String kind, String status, String covered) {
        listener.onMessage("""
                {"eventId":"%s","eventType":"InvoiceKsefStatusChanged","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                 "producer":"billing-service","aggregateType":"SalesOrder","aggregateId":"%s","payload":{
                 "invoiceId":"%s","invoiceNumber":"FZ/2026/12/0001","kind":"%s","companyId":"%s","salesOrderId":%s,
                 "ksefStatus":"%s","ksefNumber":null,"errorCode":"KSEF_450","coveredByAdvances":%s}}"""
                .formatted(eventId, order, UUID.randomUUID(), kind, forCompany, order == null ? "null" : "\"" + order + "\"",
                        status, covered));
    }

    Boolean advanceCovered(String order) {
        return jdbc.queryForObject("SELECT advance_covered FROM sales_orders WHERE id = ?::uuid", Boolean.class, order);
    }

    @Test
    void ksefRejectedAdvanceUncoversTheOrderAndARetryCoversItAgain() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "ADVANCE", true);
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");

        UUID rejected = UUID.randomUUID();
        ksef(rejected, company, o[0], "ADVANCE", "REJECTED", "false");
        assertThat(advanceCovered(o[0])).isFalse();
        assertThat(invoiceStatus(o[0])).isEqualTo("NOT_INVOICED");
        assertThat(invoicedBase(o[1])).isZero();

        ksef(UUID.randomUUID(), company, o[0], "ADVANCE", "PENDING", "true");
        assertThat(advanceCovered(o[0])).isTrue();
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");

        ksef(rejected, company, o[0], "ADVANCE", "REJECTED", "false"); // redelivered: applied once
        assertThat(advanceCovered(o[0])).isTrue();
    }

    @Test
    void ksefStatusWithoutCoverageOrOfAnotherCompanyChangesNothing() throws Exception {
        String[] o = orderOf10();
        issued(o[0], "ADVANCE", true);

        ksef(UUID.randomUUID(), company, o[0], "ADVANCE", "SENT", "null");
        ksef(UUID.randomUUID(), company, o[0], "DIRECT", "ACCEPTED", "null");
        ksef(UUID.randomUUID(), UUID.randomUUID(), o[0], "ADVANCE", "REJECTED", "false");
        assertThatCode(() -> ksef(UUID.randomUUID(), company, null, "ADVANCE", "REJECTED", "false"))
                .doesNotThrowAnyException(); // keyed by the invoice: no order to update

        assertThat(advanceCovered(o[0])).isTrue();
        assertThat(invoiceStatus(o[0])).isEqualTo("INVOICED");
    }

    // ------------------------------------------------------------------------------------------ WS-4 Task 8

    BigDecimal advanceGross(String order) {
        return jdbc.queryForObject("SELECT advance_gross FROM sales_orders WHERE id = ?::uuid", BigDecimal.class, order);
    }

    @Test
    void advanceIssuedAndCancelledMoveAdvanceGross() throws Exception {
        String[] o = orderOf10();
        assertThat(advanceGross(o[0])).isEqualByComparingTo("0.00");

        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "200.50");
        assertThat(advanceGross(o[0])).isEqualByComparingTo("500.50");

        sendGross(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "ADVANCE", "ZAL", false, "300.00");
        assertThat(advanceGross(o[0])).isEqualByComparingTo("200.50");
        get(o[0], SALES).andExpect(status().isOk()).andExpect(jsonPath("$.advanceGross").value(200.5));
    }

    @Test
    void korZalSignedGrossMovesIt() throws Exception {
        String[] o = orderOf10();
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");

        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR_ZAL", false,
                "-300.00");

        assertThat(advanceGross(o[0])).isEqualByComparingTo("0.00");
    }

    @Test
    void korZalCancelRestores() throws Exception {
        String[] o = orderOf10();
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR_ZAL", false,
                "-100.00");
        assertThat(advanceGross(o[0])).isEqualByComparingTo("200.00");

        sendGross(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT_CORRECTION", "KOR_ZAL", false,
                "-100.00");

        assertThat(advanceGross(o[0])).isEqualByComparingTo("300.00");
    }

    @Test
    void duplicateAdvanceEventMovesAdvanceGrossOnce() throws Exception {
        String[] o = orderOf10();
        UUID eventId = UUID.randomUUID();

        sendGross(eventId, "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");
        sendGross(eventId, "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");

        assertThat(advanceGross(o[0])).isEqualByComparingTo("300.00");
    }

    @Test
    void ksefStatusChangedDoesNotMoveIt() throws Exception {
        String[] o = orderOf10();
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", true, "300.00");

        ksef(UUID.randomUUID(), company, o[0], "ADVANCE", "REJECTED", "false");
        ksef(UUID.randomUUID(), company, o[0], "ADVANCE", "PENDING", "true");
        ksef(UUID.randomUUID(), company, o[0], "ADVANCE", "SENT", "null");

        assertThat(advanceGross(o[0])).isEqualByComparingTo("300.00");
    }

    @Test
    void otherKindsDoNotMoveIt() throws Exception {
        String[] o = orderOf10();

        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT", "VAT", false, "615.00",
                delta(o[1], 5));
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT", "ROZ", false, "315.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "PROFORMA", null, false, "1230.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR", false,
                "-123.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "DIRECT_CORRECTION", "KOR_ROZ", false,
                "-100.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceCancelled", company, o[0], "DIRECT", "VAT", false, "615.00",
                delta(o[1], -5));
        sendGross(UUID.randomUUID(), "InvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "300.00");
        sendGross(UUID.randomUUID(), "DirectInvoiceIssued", company, o[0], "ADVANCE", "ZAL", false, "abc");

        assertThat(advanceGross(o[0])).isEqualByComparingTo("0.00");
        assertThat(invoicedBase(o[1])).isZero();
    }
}
