package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Black storno of cash documents of a closed period (spec §5.4.1, decision 7) through the API on the real schema. */
@Tag("integration")
class CashStornoIT extends SettlementItBase {

    /** Direct invoices are issued with today's real date, so these tests run on the real day (clock at 10:00). */
    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today);
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private ResultActions storno(String paymentId, LocalDate date, String reason, String roles) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        if (date != null) {
            in.put("date", date.toString());
        }
        if (reason != null) {
            in.put("reason", reason);
        }
        return send(post(BASE + "/payment-journal/{id}/storno", paymentId), in, roles);
    }

    private JsonNode stornoed(String paymentId, LocalDate date, String reason) throws Exception {
        return body(storno(paymentId, date, reason, FINANCE).andExpect(status().isCreated()));
    }

    private void close(String registerId, LocalDate periodTo) throws Exception {
        send(post(BASE + "/cash-registers/{id}/reports", registerId), Map.of("periodTo", periodTo.toString()), FINANCE)
                .andExpect(status().isCreated());
    }

    private JsonNode payment(String id) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", id), null, FINANCE).andExpect(status().isOk()));
    }

    private JsonNode register(String id) throws Exception {
        return body(send(get(BASE + "/cash-registers/{id}", id), null, FINANCE).andExpect(status().isOk()));
    }

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    /** A KP of the buyer dated {@code date}, allocated to {@code invoiceId} for {@code amount} (or not allocated). */
    private JsonNode kpOfBuyer(String registerId, String amount, LocalDate date, String invoiceId) throws Exception {
        Map<String, Object> in = cash("IN", registerId, amount, date);
        in.put("purpose", "COUNTERPARTY");
        in.put("counterpartyId", buyer.toString());
        if (invoiceId != null) {
            in.put("allocations", List.of(row("SALES_INVOICE", invoiceId, amount)));
        }
        return paid(in);
    }

    /** KP 300.00 dated 5 days ago, allocated to an FV 615.00; the report closed through yesterday. */
    private record Scenario(String register, String invoice, String kp) {
    }

    private Scenario paidAndClosed() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "1000.00");
        String fv = id(fv615(buyer));
        String kp = id(kpOfBuyer(k1, "300.00", today.minusDays(5), fv));
        assertThat(settledOf(fv)).isEqualByComparingTo("300.00");
        close(k1, today.minusDays(1));
        return new Scenario(k1, fv, kp);
    }

    private String releaseOriginOfAllocationTo(String invoiceId) {
        return jdbc.queryForObject("SELECT release_origin FROM payment_allocations WHERE invoice_id = ?::uuid",
                String.class, invoiceId);
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void stornoOfKpCreatesKwPairAllocatedBothWays() throws Exception {
        Scenario s = paidAndClosed();
        JsonNode before = payment(s.kp());
        assertThat(before.get("actions").get("canStorno").asBoolean()).isTrue();
        assertThat(before.get("actions").get("canCancel").asBoolean()).isFalse();

        JsonNode kw = stornoed(s.kp(), today, "zwrot towaru");

        assertThat(kw.get("number").asString()).isEqualTo("KW/K1/" + today.getYear() + "/0001");
        assertThat(kw.get("docType").asString()).isEqualTo("KW");
        assertThat(kw.get("direction").asString()).isEqualTo("OUT");
        assertThat(kw.get("purpose").asString()).isEqualTo("COUNTERPARTY");
        assertThat(kw.get("amount").asString()).isEqualTo("300.00");
        assertThat(kw.get("date").asString()).isEqualTo(today.toString());
        assertThat(kw.get("counterparty").get("id").asString()).isEqualTo(buyer.toString());
        assertThat(kw.get("description").asString()).isEqualTo("Storno " + before.get("number").asString()
                + ": zwrot towaru");
        assertThat(kw.get("reverses").get("id").asString()).isEqualTo(s.kp());
        assertThat(kw.get("allocated").asString()).isEqualTo("300.00");
        assertThat(kw.get("unallocated").asString()).isEqualTo("0.00");
        assertThat(kw.get("actions").get("canStorno").asBoolean()).isFalse();
        JsonNode pair = kw.get("allocations").get(0);
        assertThat(pair.get("targetType").asString()).isEqualTo("PAYMENT");
        assertThat(pair.get("targetId").asString()).isEqualTo(s.kp());
        assertThat(pair.get("origin").asString()).isEqualTo("STORNO");
        assertThat(pair.get("status").asString()).isEqualTo("LIVE");

        JsonNode original = payment(s.kp());
        assertThat(original.get("reversedBy").get("id").asString()).isEqualTo(id(kw));
        assertThat(original.get("allocated").asString()).isEqualTo("300.00");
        assertThat(original.get("unallocated").asString()).isEqualTo("0.00");
        assertThat(original.get("actions").get("canStorno").asBoolean()).isFalse();
        assertThat(original.get("status").asString()).isEqualTo("POSTED");

        assertThat(settledOf(s.invoice())).isEqualByComparingTo("0.00");
        assertThat(paymentStatusOf(s.invoice())).isEqualTo("UNPAID");
        assertThat(releaseOriginOfAllocationTo(s.invoice())).isEqualTo("STORNO");
        assertThat(jdbc.queryForObject("SELECT release_reason FROM payment_allocations WHERE invoice_id = ?::uuid",
                String.class, s.invoice())).isEqualTo("zwrot towaru");
        assertThat(allocationRows()).isEqualTo(2);
        assertThat(register(s.register()).get("balance").asString()).isEqualTo("1000.00");
        assertThat(auditActions()).contains("PAYMENT_STORNO", "ALLOCATION_RELEASED");
        assertThat(jdbc.queryForObject("SELECT details->>'stornoNumber' FROM finance_audit WHERE company_id = ?"
                + " AND action = 'PAYMENT_STORNO'", String.class, seller)).isEqualTo(kw.get("number").asString());
    }

    @Test
    void stornoInOpenPeriodIs409() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "0.00");
        String kp = id(kpOfBuyer(k1, "100.00", today.minusDays(2), null));
        close(k1, today.minusDays(3)); // the KP's day is still open
        storno(kp, today, "błąd", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_STORNO_NOT_ALLOWED"));
        assertThat(payment(kp).get("actions").get("canStorno").asBoolean()).isFalse();
        assertThat(payment(kp).get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(paymentRows()).isEqualTo(1);
    }

    @Test
    void stornoTwiceOrOfStornoOrNonCashIs409() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "500.00");
        String kp = id(paid(cash("IN", k1, "100.00", today.minusDays(5))));
        String cancelled = id(paid(cash("IN", k1, "50.00", today.minusDays(5))));
        cancelPayment(cancelled, "pomyłka").andExpect(status().isOk());
        String bank = id(paid(transfer("IN", buyer, "100.00", today.minusDays(5))));
        close(k1, today.minusDays(1));

        storno(kp, today, null, FINANCE).andExpect(status().isBadRequest());
        storno(kp, null, "błąd", FINANCE).andExpect(status().isBadRequest());
        storno(kp, today.minusDays(1), "błąd", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_DATE_IN_CLOSED_PERIOD"));
        storno(kp, today.plusDays(1), "błąd", FINANCE).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_DATE_INVALID"));
        mvc.perform(as(post(BASE + "/payment-journal/{id}/storno", kp), UUID.randomUUID(), FINANCE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"" + today + "\",\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());

        String kw = id(stornoed(kp, today, "błąd"));
        // the next day the storno's own day is closed too, so only the "storno itself" guard can refuse it
        LocalDate tomorrow = today.plusDays(1);
        today(tomorrow);
        close(k1, today);
        storno(kp, tomorrow, "jeszcze raz", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_STORNO_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("already reversed")));
        storno(kw, tomorrow, "storno storna", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_STORNO_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("storno itself")));
        storno(bank, tomorrow, "błąd", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_STORNO_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("only cash")));
        storno(cancelled, tomorrow, "błąd", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_STORNO_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("cancelled")));
        assertThat(paymentRows()).isEqualTo(4);
        assertThat(register(k1).get("balance").asString()).isEqualTo("500.00");
    }

    /** Decision 7: OTHER and bank operations are linked by {@code reverses} only; a deposit reverses as a withdrawal. */
    @Test
    void stornoOfOtherPurposeLinksWithoutAllocation() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "1000.00");
        String other = id(paid(cash("IN", k1, "100.00", today.minusDays(5))));
        Map<String, Object> depositIn = cash("OUT", k1, "200.00", today.minusDays(5));
        depositIn.put("purpose", "BANK_DEPOSIT");
        String deposit = id(paid(depositIn));
        close(k1, today.minusDays(1));

        JsonNode kw = stornoed(other, today, "błędny dokument");
        assertThat(kw.get("docType").asString()).isEqualTo("KW");
        assertThat(kw.get("purpose").asString()).isEqualTo("OTHER");
        assertThat(kw.get("reverses").get("id").asString()).isEqualTo(other);
        assertThat(kw.get("allocated").asString()).isEqualTo("0.00");
        assertThat(kw.get("allocations")).isEmpty();

        JsonNode kp = stornoed(deposit, today, "wpłata nie doszła");
        assertThat(kp.get("docType").asString()).isEqualTo("KP");
        assertThat(kp.get("purpose").asString()).isEqualTo("BANK_WITHDRAWAL");
        assertThat(kp.get("amount").asString()).isEqualTo("200.00");
        assertThat(payment(deposit).get("reversedBy").get("id").asString()).isEqualTo(id(kp));
        assertThat(allocationRows()).isZero();
        assertThat(register(k1).get("balance").asString()).isEqualTo("1000.00"); // 1000 + 100 - 200 - 100 + 200
    }

    /** Review Focus 2: a storno takes the number of its own date's year, the report kept the old one. */
    @Test
    void stornoAcrossYearTakesNumberOfItsOwnDate() throws Exception {
        LocalDate dec30 = LocalDate.of(2026, 12, 30);
        today(dec30);
        String k1 = cashRegister("K1", dec30, "0.00");
        String kp = id(paid(cash("IN", k1, "100.00", dec30)));
        today(LocalDate.of(2027, 1, 2));
        close(k1, LocalDate.of(2026, 12, 31));
        assertThat(jdbc.queryForObject("SELECT number FROM cash_reports WHERE company_id = ?", String.class, seller))
                .isEqualTo("RK/K1/2026/001");

        JsonNode kw = stornoed(kp, LocalDate.of(2027, 1, 2), "błąd");

        assertThat(kw.get("number").asString()).isEqualTo("KW/K1/2027/0001");
        assertThat(kw.get("date").asString()).isEqualTo("2027-01-02");
        assertThat(register(k1).get("balance").asString()).isEqualTo("0.00");
    }

    @Test
    void stornoOnlyManage403ForSupervisor() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "500.00");
        String kp = id(paid(cash("IN", k1, "100.00", today.minusDays(5))));
        close(k1, today.minusDays(1));
        storno(kp, today, "błąd", "WAREHOUSE_SUPERVISOR").andExpect(status().isForbidden());
        storno(kp, today, "błąd", "SALES_MANAGER").andExpect(status().isForbidden());
        storno(kp, today, "błąd", "WAREHOUSE_OPERATOR").andExpect(status().isForbidden());
        JsonNode asSupervisor = body(send(get(BASE + "/payment-journal/{id}", kp), null, "WAREHOUSE_SUPERVISOR"));
        assertThat(asSupervisor.get("actions").get("canStorno").asBoolean()).isFalse();
        storno(kp, today, "błąd", "COMPANY_ADMIN").andExpect(status().isCreated());
        assertThat(paymentRows()).isEqualTo(2);
    }

    /** Cancelling the storno (its day is open) releases the pair; the invoice allocation stays released. */
    @Test
    void cancellingTheStornoLeavesOriginalUnallocated() throws Exception {
        Scenario s = paidAndClosed();
        String kw = id(stornoed(s.kp(), today, "zwrot"));

        cancelPayment(kw, "storno pomyłkowe").andExpect(status().isOk());

        JsonNode original = payment(s.kp());
        assertThat(original.get("reversedBy").isNull()).isTrue();
        assertThat(original.get("allocated").asString()).isEqualTo("0.00");
        assertThat(original.get("unallocated").asString()).isEqualTo("300.00");
        assertThat(original.get("actions").get("canStorno").asBoolean()).isTrue();
        assertThat(payment(kw).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT release_origin FROM payment_allocations WHERE payment_id = ?::uuid",
                String.class, kw)).isEqualTo("PAYMENT_CANCELLED");
        assertThat(settledOf(s.invoice())).isEqualByComparingTo("0.00");
        assertThat(releaseOriginOfAllocationTo(s.invoice())).isEqualTo("STORNO");
        assertThat(register(s.register()).get("balance").asString()).isEqualTo("1300.00");
        // the original can be allocated again
        allocate(s.kp(), List.of(row("SALES_INVOICE", s.invoice(), "300.00")), null).andExpect(status().isOk());
        assertThat(settledOf(s.invoice())).isEqualByComparingTo("300.00");
    }

    /** Review fix 1: a document with a posted storno cannot be cancelled, even when a reopen puts it back in the open period. */
    @Test
    void reversedDocumentCannotBeCancelledAfterReopen() throws Exception {
        Scenario s = paidAndClosed();
        String kw = id(stornoed(s.kp(), today, "zwrot"));
        String rk = jdbc.queryForObject("SELECT id::text FROM cash_reports WHERE register_id = ?::uuid", String.class,
                s.register());
        send(post(BASE + "/cash-reports/{id}/reopen", rk), Map.of("reason", "kontrola"), "COMPANY_ADMIN")
                .andExpect(status().isOk());
        JsonNode original = payment(s.kp());
        assertThat(original.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(original.get("actions").get("canStorno").asBoolean()).isFalse();

        cancelPayment(s.kp(), "pomyłka").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_CANCEL_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("cancel the storno first")));
        assertThat(payment(s.kp()).get("status").asString()).isEqualTo("POSTED");
        assertThat(payment(s.kp()).get("allocated").asString()).isEqualTo("300.00");

        cancelPayment(kw, "storno pomyłkowe").andExpect(status().isOk());
        assertThat(payment(s.kp()).get("actions").get("canCancel").asBoolean()).isTrue();
        cancelPayment(s.kp(), "pomyłka").andExpect(status().isOk());
        assertThat(register(s.register()).get("balance").asString()).isEqualTo("1000.00");
        assertThat(settledOf(s.invoice())).isEqualByComparingTo("0.00");
    }

    /** Ruling on review 3: a storno is undone (cancelled) only by MANAGE, as it is created. */
    @Test
    void cancellingAStornoNeedsManage() throws Exception {
        Scenario s = paidAndClosed();
        String kw = id(stornoed(s.kp(), today, "zwrot"));
        for (String role : List.of("SALES_MANAGER", "WAREHOUSE_SUPERVISOR")) {
            JsonNode view = body(send(get(BASE + "/payment-journal/{id}", kw), null, role));
            assertThat(view.get("actions").get("canCancel").asBoolean()).as(role).isFalse();
            send(post(BASE + "/payment-journal/{id}/cancel", kw), Map.of("reason", "pomyłka"), role)
                    .andExpect(status().isForbidden());
        }
        assertThat(payment(kw).get("status").asString()).isEqualTo("POSTED");
        // an ordinary document of the open period stays cancellable by OPERATE
        String kp = id(paid(cash("IN", s.register(), "5.00", today)));
        send(post(BASE + "/payment-journal/{id}/cancel", kp), Map.of("reason", "pomyłka"), "SALES_MANAGER")
                .andExpect(status().isOk());
        assertThat(payment(kw).get("actions").get("canCancel").asBoolean()).isTrue(); // finance
        send(post(BASE + "/payment-journal/{id}/cancel", kw), Map.of("reason", "pomyłka"), "COMPANY_ADMIN")
                .andExpect(status().isOk());
    }

    @Test
    void stornoOnArchivedRegisterIs409() throws Exception {
        String k1 = cashRegister("K1", today.minusDays(10), "0.00");
        String kp = id(paid(cash("IN", k1, "100.00", today.minusDays(5))));
        paid(cash("OUT", k1, "100.00", today.minusDays(5)));
        close(k1, today.minusDays(1));
        send(post(BASE + "/cash-registers/{id}/archive", k1), null, FINANCE).andExpect(status().isOk());
        assertThat(payment(kp).get("actions").get("canStorno").asBoolean()).isFalse();
        storno(kp, today, "błąd", FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
        assertThat(paymentRows()).isEqualTo(2);
    }

    /** The two allocations of a storno pair are the books' netting: a hand release is refused, the flag says so. */
    @Test
    void stornoPairAllocationCannotBeReleasedByHand() throws Exception {
        Scenario s = paidAndClosed();
        JsonNode kw = stornoed(s.kp(), today, "zwrot");
        JsonNode pair = kw.get("allocations").get(0);
        assertThat(pair.get("actions").get("canRelease").asBoolean()).isFalse();
        assertThat(payment(s.kp()).get("allocations").get(0).get("actions").get("canRelease").asBoolean()).isFalse();
        // an ordinary allocation of the same payment view keeps its flag
        send(post(BASE + "/payment-allocations/{id}/release", pair.get("id").asString()), Map.of("reason", "pomyłka"),
                FINANCE).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_NOT_RELEASABLE"));
        assertThat(payment(id(kw)).get("allocations").get(0).get("status").asString()).isEqualTo("LIVE");
    }

    /** The journal list names the storno partner of a row, with a constant number of statements. */
    @Test
    void journalRowsNameTheirStornoPartnerWithoutOneQueryPerRow() throws Exception {
        Scenario s = paidAndClosed();
        JsonNode kw = stornoed(s.kp(), today, "zwrot");
        JsonNode list = body(send(get(BASE + "/payment-journal?size=50"), null, FINANCE).andExpect(status().isOk()));
        for (JsonNode row : list.get("content")) {
            if (row.get("id").asString().equals(s.kp())) {
                assertThat(row.get("reversedByNumber").asString()).isEqualTo(kw.get("number").asString());
                assertThat(row.get("reversesNumber").isNull()).isTrue();
            } else if (row.get("id").asString().equals(id(kw))) {
                assertThat(row.get("reversesNumber").asString()).isEqualTo(payment(s.kp()).get("number").asString());
                assertThat(row.get("reversedByNumber").isNull()).isTrue();
            }
        }
        int one = statements.count(() -> quietlyGet(BASE + "/payment-journal?size=50"));
        for (int i = 0; i < 8; i++) {
            paid(cash("IN", s.register(), "1.00", today));
        }
        assertThat(statements.count(() -> quietlyGet(BASE + "/payment-journal?size=50"))).isEqualTo(one);
    }

    @Test
    void allocationViewNamesTheKindOfItsTarget() throws Exception {
        Scenario s = paidAndClosed();
        JsonNode view = payment(s.kp());
        JsonNode row = view.get("allocations").get(0);
        assertThat(row.get("targetType").asString()).isEqualTo("SALES_INVOICE");
        assertThat(row.get("targetKind").asString()).isEqualTo("DIRECT");
        JsonNode pair = stornoed(s.kp(), today, "zwrot").get("allocations").get(0);
        assertThat(pair.get("targetKind").isNull()).isTrue();
    }

    private void quietlyGet(String url) {
        try {
            send(get(url), null, FINANCE);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
