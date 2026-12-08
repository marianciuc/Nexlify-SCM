package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * Review focus 1 (WS-4): a paid invoice changed underneath its payments, in any order and at the same time. After every
 * step the money reconciliation (M1–M7) is empty: {@code settled} equals the live allocations and stays inside
 * {@code [min(0, payable), max(0, payable)]}, nothing is deleted.
 */
@Tag("integration")
class SettlementSequencesIT extends SettlementItBase {

    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today(java.time.LocalDate.now(NexlifyTime.ZONE)); // 10:00 Warsaw: a whole second
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    private JsonNode view(String invoiceId) throws Exception {
        return body(read(invoiceId).andExpect(status().isOk()));
    }

    private ResultActions correct(String invoiceId, String json) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String qtyCorrection(JsonNode invoice, String quantity) {
        return "{\"reason\":\"Zwrot towaru\",\"lines\":[{\"invoiceLineId\":\"%s\",\"quantity\":\"%s\"}]}"
                .formatted(invoice.get("lines").get(0).get("id").asString(), quantity);
    }

    private static final String ZERO_ALL = "{\"reason\":\"Zwrot całości\",\"zeroAll\":true}";

    /** A bank payment of {@code party} allocated to {@code invoiceId} (no rows when {@code invoiceId} is null). */
    private JsonNode bankPayment(UUID party, String direction, String amount, String invoiceId) throws Exception {
        Map<String, Object> in = transfer(direction, party, amount, clockDay());
        if (invoiceId != null) {
            in.put("allocations", List.of(row("SALES_INVOICE", invoiceId, amount)));
        }
        return paid(in);
    }

    private List<Map<String, Object>> allocationsOn(String invoiceId) {
        return jdbc.queryForList("""
                SELECT id, payment_id, amount, status, origin, release_origin, replaces_allocation_id
                FROM payment_allocations WHERE company_id = ? AND invoice_id = ?::uuid ORDER BY created_at, id""",
                seller, invoiceId);
    }

    private String unallocated(String paymentId) {
        return jdbc.queryForObject("SELECT amount - allocated_amount FROM payment_entries WHERE id = ?::uuid"
                + " AND company_id = ?", BigDecimal.class, paymentId, seller).toPlainString();
    }

    // ------------------------------------------------------------------------------------------ sequences

    /** What the steps of one case share: the invoice whose status is checked, its order, payments and corrections. */
    private final class Run {
        JsonNode subject;
        Order order;
        final List<String> payments = new ArrayList<>();
        final List<String> corrections = new ArrayList<>();

        void step(String step) throws Exception {
            String[] parts = step.split(" ");
            switch (parts[0]) {
                case "pay" -> {
                    String amount = parts.length > 1 ? parts[1] : view(id(subject)).get("open").asString();
                    payments.add(id(bankPayment(buyer, "IN", amount, id(subject))));
                }
                case "refund" -> {
                    String amount = new BigDecimal(view(id(subject)).get("open").asString()).negate().toPlainString();
                    payments.add(id(bankPayment(buyer, "OUT", amount, id(subject))));
                }
                case "correct" -> corrections.add(id(body(correct(id(subject), qtyCorrection(subject, "3"))
                        .andExpect(status().isCreated()))));
                case "correctToZero", "korRozNegative" -> corrections.add(id(body(correct(id(subject), ZERO_ALL)
                        .andExpect(status().isCreated()))));
                case "cancelCorrection" -> cancel(corrections.removeLast()).andExpect(status().isOk());
                case "cancelPayment", "cancelRefund" -> cancelPayment(payments.getLast(), "Pomyłka")
                        .andExpect(status().isOk());
                case "release" -> {
                    String newest = allocationsOn(id(subject)).stream().filter(a -> "LIVE".equals(a.get("status")))
                            .map(a -> a.get("id").toString()).reduce((a, b) -> b).orElseThrow();
                    release(newest, "Błędne przypisanie").andExpect(status().isOk());
                }
                case "cancelInvoice" -> {
                    while (!corrections.isEmpty()) {
                        cancel(corrections.removeLast()).andExpect(status().isOk());
                    }
                    cancel(id(subject)).andExpect(status().isOk());
                }
                case "advance" -> {
                    order = new Order();
                    order.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia Bałtyk sp. z o.o.",
                            "5833012343", "ul. Długa 5", "80-001", "Gdańsk", "PL");
                    order.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
                    order.publish();
                    subject = body(mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"615.00\",\"paidAt\":\"%s\"}"
                                    .formatted(order.id, clockDay()))).andExpect(status().isCreated()));
                }
                case "roz" -> {
                    order.wz(order.lines.getFirst().orderLineId(), 8, clockDay()).publish();
                    subject = body(issue(order.id, "DIRECT").andExpect(status().isCreated()));
                    assertThat(subject.get("gross").asString()).isEqualTo("369.00");
                }
                default -> throw new IllegalArgumentException(step);
            }
        }
    }

    static Stream<Arguments> sequences() {
        return Stream.of(
                Arguments.of(List.of("pay", "correct", "cancelCorrection"),
                        List.of("PAID", "PAID", "PARTIALLY_PAID")),
                Arguments.of(List.of("correct", "pay", "cancelPayment"),
                        List.of("UNPAID", "PAID", "UNPAID")),
                Arguments.of(List.of("pay 400.00", "pay", "correct", "release", "cancelInvoice"),
                        List.of("PARTIALLY_PAID", "PAID", "PAID", "UNPAID", "NOT_APPLICABLE")),
                Arguments.of(List.of("pay", "correctToZero", "cancelCorrection"),
                        List.of("PAID", "PAID", "UNPAID")),
                Arguments.of(List.of("advance", "roz", "korRozNegative", "refund", "cancelRefund"),
                        List.of("UNPAID", "UNPAID", "TO_REFUND", "PAID", "TO_REFUND")));
    }

    /**
     * FV 615.00 (5 × 100.00 at 23 %) unless the case starts with an advance; "correct" takes 2 of the 5 pieces back
     * (payable 369.00), "pay" pays what is open (or the amount given), "refund" pays back what is owed to the buyer.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("sequences")
    void issuePayCorrectCancelInAnyOrderReconciles(List<String> steps, List<String> expected) throws Exception {
        Run run = new Run();
        if (!"advance".equals(steps.getFirst())) {
            run.subject = fv615(buyer);
        }
        List<String> statuses = new ArrayList<>();
        for (String step : steps) {
            clock.advance(java.time.Duration.ofSeconds(1)); // LIFO orders by created_at: one step, one second
            run.step(step);
            assertThat(SettlementReconciliation.mismatches(jdbc)).as("reconciliation after " + step).isEmpty();
            statuses.add(view(id(run.subject)).get("paymentStatus").asString());
        }
        assertThat(statuses).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_allocations WHERE company_id = ?"
                + " AND status = 'RELEASED' AND released_at IS NULL", Integer.class, seller)).isZero();
    }

    // ------------------------------------------------------------------------------------------ races

    /**
     * An allocation of a whole payment (explicit rows, then {@code autoAllocate}) races a correction to 369.00; both
     * block on the company lock and are let go in each order. Allocation first: the correction releases LIFO. Correction
     * first: the explicit 615.00 no longer fits (409), the automatic plan is made under the lock and takes 369.00.
     */
    @Test
    void allocationConcurrentWithCorrectionReconciles() throws Exception {
        for (boolean auto : List.of(false, true)) {
            for (boolean allocationFirst : List.of(true, false)) {
                String round = (auto ? "auto" : "explicit") + (allocationFirst ? ", allocation first" : ", correction first");
                UUID party = counterparty("Odbiorca " + round, "5833012343", true, false);
                JsonNode fv = directInvoiceOf(party);
                String p = id(bankPayment(party, "IN", "615.00", null));
                Map<String, Object> body = auto ? Map.<String, Object>of("autoAllocate", true)
                        : Map.<String, Object>of("allocations", List.of(row("SALES_INVOICE", id(fv), "615.00")));
                Callable<MockHttpServletResponse> allocation = () -> send(
                        post(BASE + "/payment-journal/{id}/allocations", p), body, FINANCE).andReturn().getResponse();
                Callable<MockHttpServletResponse> correction = () -> correct(id(fv), qtyCorrection(fv, "3"))
                        .andReturn().getResponse();

                List<MockHttpServletResponse> out = overlappingInOrder(allocationFirst
                        ? List.of(allocation, correction) : List.of(correction, allocation));
                MockHttpServletResponse alloc = out.get(allocationFirst ? 0 : 1);
                MockHttpServletResponse corr = out.get(allocationFirst ? 1 : 0);

                assertThat(corr.getStatus()).as(round).isEqualTo(201);
                assertThat(SettlementReconciliation.mismatches(jdbc)).as(round).isEmpty();
                if (!auto && !allocationFirst) {
                    assertThat(alloc.getStatus()).as(round).isEqualTo(409);
                    assertThat(alloc.getContentAsString()).contains("ALLOCATION_EXCEEDS_OPEN");
                    assertThat(settledOf(id(fv))).as(round).isEqualByComparingTo("0.00");
                    assertThat(unallocated(p)).as(round).isEqualTo("615.00");
                    continue;
                }
                assertThat(alloc.getStatus()).as(round + ": " + alloc.getContentAsString()).isEqualTo(200);
                assertThat(settledOf(id(fv))).as(round).isEqualByComparingTo("369.00");
                assertThat(unallocated(p)).as(round).isEqualTo("246.00");
                List<Map<String, Object>> rows = allocationsOn(id(fv));
                if (allocationFirst) { // the clock stands still here: rows are told apart by status, not by time
                    assertThat(rows).as(round).hasSize(2);
                    Map<String, Object> released = rows.stream().filter(r -> "RELEASED".equals(r.get("status")))
                            .findFirst().orElseThrow();
                    Map<String, Object> live = rows.stream().filter(r -> "LIVE".equals(r.get("status")))
                            .findFirst().orElseThrow();
                    assertThat((BigDecimal) released.get("amount")).isEqualByComparingTo("615.00");
                    assertThat(released.get("release_origin")).isEqualTo("CORRECTION");
                    assertThat((BigDecimal) live.get("amount")).isEqualByComparingTo("369.00");
                    assertThat(live.get("origin")).isEqualTo("CORRECTION");
                    assertThat(live.get("replaces_allocation_id")).isEqualTo(released.get("id"));
                } else {
                    assertThat(rows).as(round).singleElement().satisfies(r -> {
                        assertThat(r.get("status")).isEqualTo("LIVE");
                        assertThat(r.get("origin")).isEqualTo("AUTO");
                    });
                }
            }
        }
    }

    /** An allocation races the cancel of its invoice: either it is released by the cancel, or it is refused (422). */
    @Test
    void allocationConcurrentWithCancelOfInvoice() throws Exception {
        for (boolean allocationFirst : List.of(true, false)) {
            String round = allocationFirst ? "allocation first" : "cancel first";
            UUID party = counterparty("Odbiorca " + round, "5833012343", true, false);
            JsonNode fv = directInvoiceOf(party);
            String p = id(bankPayment(party, "IN", "615.00", null));
            Callable<MockHttpServletResponse> allocation = () -> allocate(p,
                    List.of(row("SALES_INVOICE", id(fv), "615.00")), null).andReturn().getResponse();
            Callable<MockHttpServletResponse> cancelling = () -> cancel(id(fv)).andReturn().getResponse();

            List<MockHttpServletResponse> out = overlappingInOrder(allocationFirst
                    ? List.of(allocation, cancelling) : List.of(cancelling, allocation));
            MockHttpServletResponse alloc = out.get(allocationFirst ? 0 : 1);
            MockHttpServletResponse cancelled = out.get(allocationFirst ? 1 : 0);

            assertThat(cancelled.getStatus()).as(round).isEqualTo(200);
            assertThat(SettlementReconciliation.mismatches(jdbc)).as(round).isEmpty();
            assertThat(settledOf(id(fv))).as(round).isEqualByComparingTo("0.00");
            assertThat(unallocated(p)).as(round).isEqualTo("615.00");
            if (allocationFirst) {
                assertThat(alloc.getStatus()).as(round).isEqualTo(200);
                assertThat(allocationsOn(id(fv))).as(round).singleElement().satisfies(r -> {
                    assertThat(r.get("status")).isEqualTo("RELEASED");
                    assertThat(r.get("release_origin")).isEqualTo("INVOICE_CANCELLED");
                });
            } else {
                assertThat(alloc.getStatus()).as(round).isEqualTo(422);
                assertThat(alloc.getContentAsString()).contains("ALLOCATION_TARGET_INVALID");
                assertThat(allocationsOn(id(fv))).as(round).isEmpty();
            }
        }
    }

    /** FV 615.00 of {@code party}. */
    private JsonNode directInvoiceOf(UUID party) throws Exception {
        return fv615(party);
    }
}
