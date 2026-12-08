package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * Direct invoices meet payments (WS-4 spec §5.8, examples §14.2): LIFO release on corrections, cancel of a paid
 * invoice, the payment fields of views and lists, the overdue filter and the lock order of issuing.
 */
@Tag("integration")
class InvoicePaymentsIT extends SettlementItBase {

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today); // 10:00 Warsaw: a whole second
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    private Map<String, Object> bank(String direction, String amount) {
        return transfer(direction, buyer, amount, clockDay());
    }

    /** A bank payment of the buyer allocated to {@code invoiceId} for its whole amount. */
    private JsonNode payInvoice(String invoiceId, String amount) throws Exception {
        return payInvoice("IN", invoiceId, amount);
    }

    private JsonNode payInvoice(String direction, String invoiceId, String amount) throws Exception {
        Map<String, Object> in = bank(direction, amount);
        in.put("allocations", List.of(row("SALES_INVOICE", invoiceId, amount)));
        return paid(in);
    }

    private JsonNode payment(String paymentId) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", paymentId), null, FINANCE).andExpect(status().isOk()));
    }

    private JsonNode view(String invoiceId) throws Exception {
        return body(read(invoiceId).andExpect(status().isOk()));
    }

    private ResultActions correct(String invoiceId, String json) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private JsonNode corrected(String invoiceId, String json) throws Exception {
        return body(correct(invoiceId, json).andExpect(status().isCreated()));
    }

    /** A correction of the invoice's first line to {@code quantity}. */
    private JsonNode correctQuantity(JsonNode invoice, String quantity) throws Exception {
        return corrected(id(invoice), "{\"reason\":\"Zwrot towaru\",\"lines\":[{\"invoiceLineId\":\"%s\",\"quantity\":\"%s\"}]}"
                .formatted(invoice.get("lines").get(0).get("id").asString(), quantity));
    }

    private JsonNode list(String query) throws Exception {
        return body(mvc.perform(as(get(BASE + "/direct-invoices" + query), seller, "COMPANY_ADMIN"))
                .andExpect(status().isOk()));
    }

    private List<String> listedNumbers(String query) throws Exception {
        List<String> out = new ArrayList<>();
        list(query).get("content").forEach(r -> out.add(r.get("number").asString()));
        return out;
    }

    /** Allocations on one invoice of this test, oldest first: amount, status, origin, release origin, replaces. */
    private List<Map<String, Object>> allocationsOn(String invoiceId) {
        return jdbc.queryForList("""
                SELECT a.id, a.payment_id, a.amount, a.status, a.origin, a.release_origin, a.replaces_allocation_id
                FROM payment_allocations a WHERE a.company_id = ? AND a.invoice_id = ?::uuid
                ORDER BY a.created_at, a.id""", seller, invoiceId);
    }

    private Map<String, Object> rowOf(List<Map<String, Object>> rows, String paymentId, String status) {
        return rows.stream().filter(r -> r.get("payment_id").toString().equals(paymentId)
                && status.equals(r.get("status"))).findFirst().orElseThrow();
    }

    private void reconciledNow() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).as("money reconciliation").isEmpty();
    }

    /** Sessions holding this test's company advisory lock (read on another connection). */
    private int companyLocksHeld() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_locks
                WHERE locktype = 'advisory' AND granted AND objsubid = 1
                  AND ((classid::bigint << 32) | objid::bigint) = hashtextextended('settlement:' || ?, 0)""",
                Integer.class, seller.toString());
    }

    /** The order of the ROZ cases: 10 × 100.00 at 23 % (gross 1230.00), a ZAL of 615.00 the WS-3 way (no payment). */
    private Order orderWithAdvance() throws Exception {
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER").contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"615.00\",\"paidAt\":\"%s\"}"
                        .formatted(o.id, clockDay()))).andExpect(status().isCreated());
        return o;
    }

    /** ROZ of 8 of the 10 pieces: delivered 984.00 − advance 615.00 = 369.00 due. */
    private JsonNode roz369(Order o) throws Exception {
        o.wz(o.lines.getFirst().orderLineId(), 8, clockDay()).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("gross").asString()).isEqualTo("369.00");
        return roz;
    }

    // ------------------------------------------------------------------------------------------ corrections

    @Test
    void example14_2() throws Exception {
        JsonNode fv = fv615(buyer);
        String dueDate = fv.get("dueDate").asString();
        JsonNode p1 = payInvoice(id(fv), "400.00");          // day 3
        clock.advance(Duration.ofDays(2));
        JsonNode p2 = payInvoice(id(fv), "215.00");          // day 5
        assertThat(paymentStatusOf(id(fv))).isEqualTo("PAID");
        clock.advance(Duration.ofHours(1));

        JsonNode kor = correctQuantity(fv, "3");             // return of 2 pcs: −200.00 net, −46.00 VAT

        assertThat(kor.get("gross").asString()).isEqualTo("-246.00");
        JsonNode after = view(id(fv));
        assertThat(after.get("payable").asString()).isEqualTo("369.00");
        assertThat(after.get("settled").asString()).isEqualTo("369.00");
        assertThat(after.get("open").asString()).isEqualTo("0.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PAID");
        List<Map<String, Object>> rows = allocationsOn(id(fv));
        assertThat(rows).hasSize(3);
        Map<String, Object> p2Released = rowOf(rows, id(p2), "RELEASED");
        assertThat((BigDecimal) p2Released.get("amount")).isEqualByComparingTo("215.00");
        assertThat(p2Released.get("release_origin")).isEqualTo("CORRECTION");
        Map<String, Object> p1Released = rowOf(rows, id(p1), "RELEASED");
        assertThat((BigDecimal) p1Released.get("amount")).isEqualByComparingTo("400.00");
        assertThat(p1Released.get("release_origin")).isEqualTo("CORRECTION");
        Map<String, Object> p1New = rowOf(rows, id(p1), "LIVE");
        assertThat((BigDecimal) p1New.get("amount")).isEqualByComparingTo("369.00");
        assertThat(p1New.get("origin")).isEqualTo("CORRECTION");
        assertThat(p1New.get("replaces_allocation_id")).isEqualTo(p1Released.get("id"));
        assertThat(payment(id(p1)).get("unallocated").asString()).isEqualTo("31.00");
        assertThat(payment(id(p2)).get("unallocated").asString()).isEqualTo("215.00");
        assertThat(jdbc.queryForList("SELECT action FROM finance_audit WHERE company_id = ? AND action LIKE 'ALLOCATION_%'"
                + " ORDER BY action", String.class, seller))
                .containsExactly("ALLOCATION_CREATED", "ALLOCATION_CREATED", "ALLOCATION_CREATED",
                        "ALLOCATION_RELEASED", "ALLOCATION_RELEASED");

        // a price correction +12.30 (3 × 103.3333 = 310.00 net): open 12.30, nothing released, the due date stays
        JsonNode raise = corrected(id(fv), "{\"reason\":\"Cena\",\"lines\":[{\"invoiceLineId\":\"%s\",\"unitPriceNet\":\"103.3333\"}]}"
                .formatted(fv.get("lines").get(0).get("id").asString()));
        assertThat(raise.get("gross").asString()).isEqualTo("12.30");
        JsonNode raised = view(id(fv));
        assertThat(raised.get("payable").asString()).isEqualTo("381.30");
        assertThat(raised.get("open").asString()).isEqualTo("12.30");
        assertThat(raised.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(raised.get("dueDate").asString()).isEqualTo(dueDate);
        assertThat(allocationsOn(id(fv))).hasSize(3);
    }

    @Test
    void paymentsBelowNewPayableReleaseNothing() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = payInvoice(id(fv), "300.00");

        correctQuantity(fv, "3");

        JsonNode after = view(id(fv));
        assertThat(after.get("payable").asString()).isEqualTo("369.00");
        assertThat(after.get("settled").asString()).isEqualTo("300.00");
        assertThat(after.get("open").asString()).isEqualTo("69.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(allocationsOn(id(fv))).singleElement().satisfies(r -> assertThat(r.get("status")).isEqualTo("LIVE"));
        assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("0.00");
    }

    @Test
    void korRozIntoNegativeReleasesAllInAndIsToRefund() throws Exception {
        JsonNode roz = roz369(orderWithAdvance());
        JsonNode p = payInvoice(id(roz), "369.00");
        assertThat(paymentStatusOf(id(roz))).isEqualTo("PAID");

        JsonNode kor = corrected(id(roz), "{\"reason\":\"Zwrot całości\",\"zeroAll\":true}");

        assertThat(kor.get("faKind").asString()).isEqualTo("KOR_ROZ");
        assertThat(kor.get("gross").asString()).isEqualTo("-984.00");
        JsonNode after = view(id(roz));
        assertThat(after.get("payable").asString()).isEqualTo("-615.00");
        assertThat(after.get("settled").asString()).isEqualTo("0.00");
        assertThat(after.get("open").asString()).isEqualTo("-615.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("TO_REFUND");
        assertThat(allocationsOn(id(roz))).singleElement().satisfies(r -> {
            assertThat(r.get("status")).isEqualTo("RELEASED");
            assertThat(r.get("release_origin")).isEqualTo("CORRECTION");
        });
        assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("369.00");
    }

    @Test
    void refundOfToRefundInvoiceMakesItPaid() throws Exception {
        JsonNode roz = roz369(orderWithAdvance());
        corrected(id(roz), "{\"reason\":\"Zwrot całości\",\"zeroAll\":true}");
        assertThat(paymentStatusOf(id(roz))).isEqualTo("TO_REFUND");

        JsonNode refund = payInvoice("OUT", id(roz), "615.00");

        assertThat(refund.get("allocated").asString()).isEqualTo("615.00");
        JsonNode after = view(id(roz));
        assertThat(after.get("settled").asString()).isEqualTo("-615.00");
        assertThat(after.get("open").asString()).isEqualTo("0.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PAID");
    }

    /** OUT side, whole: payable goes back from −615.00 to 369.00 (low = 0), so the refund of 615.00 is released. */
    @Test
    void cancelKorRozAfterRefundReleasesTheRefund() throws Exception {
        JsonNode roz = roz369(orderWithAdvance());
        JsonNode kor = corrected(id(roz), "{\"reason\":\"Zwrot całości\",\"zeroAll\":true}");
        reconciledNow();
        JsonNode refund = payInvoice("OUT", id(roz), "615.00");
        assertThat(paymentStatusOf(id(roz))).isEqualTo("PAID");
        reconciledNow();

        cancel(id(kor)).andExpect(status().isOk());

        JsonNode after = view(id(roz));
        assertThat(after.get("payable").asString()).isEqualTo("369.00");
        assertThat(after.get("settled").asString()).isEqualTo("0.00");
        assertThat(after.get("open").asString()).isEqualTo("369.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(allocationsOn(id(roz))).singleElement().satisfies(r -> {
            assertThat(r.get("payment_id").toString()).isEqualTo(id(refund));
            assertThat(r.get("status")).isEqualTo("RELEASED");
            assertThat(r.get("release_origin")).isEqualTo("CORRECTION");
        });
        assertThat(payment(id(refund)).get("unallocated").asString()).isEqualTo("615.00");
        reconciledNow();
    }

    /**
     * OUT side, partial: two KOR_ROZ take payable to −246.00 and then −615.00; a refund of 615.00 settles it; cancelling
     * the latest KOR_ROZ brings payable back to −246.00 (low = −246.00, excess 369.00), so the refund is released and
     * re-created for 246.00 with {@code replaces_allocation_id} and origin CORRECTION.
     */
    @Test
    void cancelOfLatestKorRozKeepingPayableNegativeSplitsTheRefund() throws Exception {
        JsonNode roz = roz369(orderWithAdvance());
        correctQuantity(roz, "3"); // 5 of the 8 pieces back: −615.00
        assertThat(view(id(roz)).get("payable").asString()).isEqualTo("-246.00");
        reconciledNow();
        JsonNode kor2 = corrected(id(roz), "{\"reason\":\"Zwrot reszty\",\"zeroAll\":true}"); // −369.00
        assertThat(view(id(roz)).get("payable").asString()).isEqualTo("-615.00");
        reconciledNow();
        JsonNode refund = payInvoice("OUT", id(roz), "615.00");
        assertThat(paymentStatusOf(id(roz))).isEqualTo("PAID");
        reconciledNow();

        cancel(id(kor2)).andExpect(status().isOk());

        JsonNode after = view(id(roz));
        assertThat(after.get("payable").asString()).isEqualTo("-246.00");
        assertThat(after.get("settled").asString()).isEqualTo("-246.00");
        assertThat(after.get("open").asString()).isEqualTo("0.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PAID");
        List<Map<String, Object>> rows = allocationsOn(id(roz));
        assertThat(rows).hasSize(2);
        Map<String, Object> released = rowOf(rows, id(refund), "RELEASED");
        Map<String, Object> live = rowOf(rows, id(refund), "LIVE");
        assertThat((BigDecimal) released.get("amount")).isEqualByComparingTo("615.00");
        assertThat(released.get("release_origin")).isEqualTo("CORRECTION");
        assertThat((BigDecimal) live.get("amount")).isEqualByComparingTo("246.00");
        assertThat(live.get("origin")).isEqualTo("CORRECTION");
        assertThat(live.get("replaces_allocation_id")).isEqualTo(released.get("id"));
        assertThat(payment(id(refund)).get("unallocated").asString()).isEqualTo("369.00");
        reconciledNow();
    }

    @Test
    void cancelOfCorrectionRaisingPayableReleasesNothing() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = payInvoice(id(fv), "400.00");
        JsonNode kor = correctQuantity(fv, "3"); // payable 369.00: 31.00 of the 400.00 released, 369.00 re-created
        assertThat(settledOf(id(fv))).isEqualByComparingTo("369.00");
        List<Map<String, Object>> before = allocationsOn(id(fv));

        cancel(id(kor)).andExpect(status().isOk());

        JsonNode after = view(id(fv));
        assertThat(after.get("payable").asString()).isEqualTo("615.00");
        assertThat(after.get("settled").asString()).isEqualTo("369.00");
        assertThat(after.get("open").asString()).isEqualTo("246.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(allocationsOn(id(fv))).isEqualTo(before);
        assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("31.00");
    }

    // ------------------------------------------------------------------------------------------ cancel

    @Test
    void cancelPaidInvoiceReleasesItsPayments() throws Exception {
        JsonNode fv = fv615(buyer);
        assertThat(fv.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");
        JsonNode p = payInvoice(id(fv), "615.00");
        assertThat(view(id(fv)).get("actions").get("canCancel").asBoolean()).isTrue();

        JsonNode cancelled = body(cancel(id(fv)).andExpect(status().isOk()));

        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(cancelled.get("payable").isNull()).isTrue();
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        assertThat(allocationsOn(id(fv))).singleElement().satisfies(r -> {
            assertThat(r.get("status")).isEqualTo("RELEASED");
            assertThat(r.get("release_origin")).isEqualTo("INVOICE_CANCELLED");
        });
        assertThat(jdbc.queryForObject("SELECT release_reason FROM payment_allocations WHERE company_id = ?",
                String.class, seller)).isEqualTo("Anulowanie faktury " + fv.get("number").asString());
        JsonNode after = payment(id(p));
        assertThat(after.get("allocated").asString()).isEqualTo("0.00");
        assertThat(after.get("unallocated").asString()).isEqualTo("615.00");
    }

    // ------------------------------------------------------------------------------------------ views and lists

    @Test
    void viewAndSummaryCarryPaymentFields() throws Exception {
        JsonNode fv = fv615(buyer);
        assertThat(fv.get("payable").asString()).isEqualTo("615.00");
        assertThat(fv.get("settled").asString()).isEqualTo("0.00");
        assertThat(fv.get("open").asString()).isEqualTo("615.00");
        assertThat(fv.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(fv.get("daysOverdue").asInt()).isZero();
        payInvoice(id(fv), "100.00");

        JsonNode row = list("?kind=DIRECT").get("content").get(0);
        assertThat(row.get("id").asString()).isEqualTo(id(fv));
        assertThat(row.get("payable").asString()).isEqualTo("615.00");
        assertThat(row.get("settled").asString()).isEqualTo("100.00");
        assertThat(row.get("open").asString()).isEqualTo("515.00");
        assertThat(row.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
        assertThat(row.get("daysOverdue").asInt()).isZero();
        JsonNode invoicing = body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing",
                fv.get("salesOrderId").asString()), seller, "COMPANY_ADMIN")).andExpect(status().isOk()));
        assertThat(invoicing.get("invoices").get(0).get("open").asString()).isEqualTo("515.00");
        assertThat(invoicing.get("invoices").get(0).get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");

        // non-items: amounts null, NOT_APPLICABLE; an advance never ages
        JsonNode kor = correctQuantity(fv, "4");
        assertThat(kor.get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(kor.get("payable").isNull()).isTrue();
        assertThat(kor.get("settled").isNull()).isTrue();
        assertThat(kor.get("open").isNull()).isTrue();
        assertThat(kor.get("daysOverdue").isNull()).isTrue();
        Order o = new Order();
        o.line("B", "szt.", 1, 1, "100.0000", "100.00", "23");
        o.publish();
        JsonNode proforma = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));
        assertThat(proforma.get("paymentStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(proforma.get("open").isNull()).isTrue();
        Order a = orderWithAdvance();
        JsonNode zal = list("?kind=ADVANCE&salesOrderId=" + a.id).get("content").get(0);
        assertThat(zal.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(zal.get("open").asString()).isEqualTo("615.00");
        assertThat(zal.get("daysOverdue").isNull()).isTrue();
    }

    @Test
    void listFiltersByPaymentStatusAndOverdue() throws Exception {
        String unpaid = fv615(buyer).get("number").asString();
        JsonNode partial = fv615(buyer);
        payInvoice(id(partial), "15.00");
        JsonNode paid = fv615(buyer);
        payInvoice(id(paid), "615.00");
        JsonNode roz = roz369(orderWithAdvance());
        corrected(id(roz), "{\"reason\":\"Zwrot\",\"zeroAll\":true}");
        JsonNode due = directInvoice(buyer, 1, "10.0000", "10.00", 0, false); // due today

        assertThat(listedNumbers("?paymentStatus=UNPAID&kind=DIRECT")).containsExactlyInAnyOrder(unpaid,
                due.get("number").asString());
        assertThat(listedNumbers("?paymentStatus=PARTIALLY_PAID")).containsExactly(partial.get("number").asString());
        assertThat(listedNumbers("?paymentStatus=PAID")).containsExactly(paid.get("number").asString());
        assertThat(listedNumbers("?paymentStatus=TO_REFUND")).containsExactly(roz.get("number").asString());
        assertThat(listedNumbers("?paymentStatus=NOT_APPLICABLE")).hasSize(1)
                .allSatisfy(n -> assertThat(n).startsWith("FK/")); // the KOR_ROZ
        assertThat(listedNumbers("?paymentStatus=unpaid&kind=ADVANCE")).hasSize(1); // the ZAL; names are case-blind
        assertThat(list("?paymentStatus=PAID").get("totalElements").asInt()).isEqualTo(1);
        mvc.perform(as(get(BASE + "/direct-invoices?paymentStatus=OVERDUE"), seller, "COMPANY_ADMIN"))
                .andExpect(status().isBadRequest());

        assertThat(listedNumbers("?overdue=true")).isEmpty(); // nothing is past its due day yet
        assertThat(listedNumbers("?overdue=false")).hasSize(7);
        today(today.plusDays(1));
        assertThat(listedNumbers("?overdue=true")).containsExactly(due.get("number").asString());
        assertThat(listedNumbers("?overdue=true&paymentStatus=PAID")).isEmpty();
        today(today.plusDays(15)); // the 14-day invoices are due too; the paid and the refunded ones are not open
        assertThat(listedNumbers("?overdue=true")).containsExactlyInAnyOrder(due.get("number").asString(), unpaid,
                partial.get("number").asString());
    }

    @Test
    void overdueFlipsTheDayAfterDue() throws Exception {
        JsonNode fv = fv615(buyer);
        LocalDate dueDate = LocalDate.parse(fv.get("dueDate").asString());
        assertThat(dueDate).isEqualTo(today.plusDays(14));

        clock.set(dueDate.atTime(23, 59, 59).atZone(NexlifyTime.ZONE).toInstant()); // the last second of the due day
        assertThat(view(id(fv)).get("daysOverdue").asInt()).isZero();
        assertThat(listedNumbers("?overdue=true")).isEmpty();

        clock.set(dueDate.plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant()); // midnight in Warsaw
        assertThat(view(id(fv)).get("daysOverdue").asInt()).isEqualTo(1);
        assertThat(list("?overdue=true").get("content").get(0).get("daysOverdue").asInt()).isEqualTo(1);

        today(dueDate.plusDays(30));
        assertThat(view(id(fv)).get("daysOverdue").asInt()).isEqualTo(30);
        payInvoice(id(fv), "615.00"); // paid late: no longer overdue
        assertThat(view(id(fv)).get("daysOverdue").asInt()).isZero();
        assertThat(listedNumbers("?overdue=true")).isEmpty();
    }

    // ------------------------------------------------------------------------------------------ locks

    @Test
    void issueHoldsNoLockWhileInventoryAnswers() throws Exception {
        String k1 = cashRegister("K1", today, "0.00");
        Order o = new Order();
        UUID line = o.line("A", "szt.", 1, 1, "100.0000", "100.00", "23");
        o.wz(line, 1, today);
        InvoiceSource snapshot = o.snapshot();
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        doAnswer(inv -> {
            asked.countDown();
            assertThat(answer.await(30, TimeUnit.SECONDS)).isTrue();
            return snapshot;
        }).when(inventory).fetch(eq(seller), eq(o.id));

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MockHttpServletResponse> issuing = pool.submit(() -> issue(o.id, "DIRECT").andReturn().getResponse());
            assertThat(asked.await(10, TimeUnit.SECONDS)).as("inventory is being asked").isTrue();

            // meanwhile a KP of the same company goes through: the company lock is not held
            JsonNode kp = paid(cash("IN", k1, "50.00", today));
            assertThat(kp.get("number").asString()).startsWith("KP/K1/");
            assertThat(issuing.isDone()).isFalse();

            answer.countDown();
            MockHttpServletResponse issued = issuing.get(30, TimeUnit.SECONDS);
            assertThat(issued.getStatus()).isEqualTo(201);
        } finally {
            answer.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * A KOR_ZAL of an advance without a stored FA(3) document (as the dev seed ships one) builds that document from the
     * order snapshot asked before the company lock: inventory is asked once, and never while the lock is held.
     */
    @Test
    void korZalOfAdvanceWithoutStoredXmlAsksInventoryOnlyBeforeTheLock() throws Exception {
        Order o = orderWithAdvance();
        String zalId = jdbc.queryForObject("SELECT id::text FROM invoices WHERE issuer_company_id = ?"
                + " AND sales_order_id = ? AND kind = 'ADVANCE'", String.class, seller, o.id);
        jdbc.update("DELETE FROM invoice_documents WHERE invoice_id = ?::uuid AND doc_kind = 'XML'", zalId);
        jdbc.update("UPDATE invoices SET xml_sha256 = NULL WHERE id = ?::uuid", zalId);
        InvoiceSource snapshot = o.snapshot();
        List<Integer> lockHoldersOnCall = new CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            lockHoldersOnCall.add(companyLocksHeld());
            return snapshot;
        }).when(inventory).fetch(eq(seller), eq(o.id));
        String zalLine = view(zalId).get("lines").get(0).get("id").asString();

        JsonNode korZal = corrected(zalId, """
                {"reason":"Zwrot zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"450.0000"}]}"""
                .formatted(zalLine));

        assertThat(korZal.get("faKind").asString()).isEqualTo("KOR_ZAL");
        assertThat(korZal.get("gross").asString()).isEqualTo("-61.50");
        assertThat(lockHoldersOnCall).as("inventory asked once, with the company lock free").containsExactly(0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice_documents WHERE invoice_id = ?::uuid"
                + " AND doc_kind = 'XML'", Integer.class, zalId)).as("the advance's document built lazily").isOne();
    }

    // ------------------------------------------------------------------------------------------ marketplace

    @Test
    void marketplaceTransferOnDirectInvoiceStill409() throws Exception {
        JsonNode fv = fv615(buyer);
        payInvoice(id(fv), "200.00");

        mvc.perform(as(post(BASE + "/invoices/{id}/payments", id(fv)), seller, "FINANCE_OFFICER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":\"10.00\",\"bookedAt\":\"%s\",\"reference\":\"R1\"}".formatted(today)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_PAYABLE"));

        Map<String, Object> row = jdbc.queryForMap("SELECT status, paid_amount, settled_amount FROM invoices"
                + " WHERE id = ?::uuid AND issuer_company_id = ?", id(fv), seller);
        assertThat(row.get("status")).isEqualTo("ISSUED");
        assertThat((BigDecimal) row.get("paid_amount")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) row.get("settled_amount")).isEqualByComparingTo("200.00");
    }
}
