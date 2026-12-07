package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Cash reports RK (spec §5.5, decisions 11 and 12, example §14.3) through the API on the real schema. */
@Tag("integration")
class CashReportIT extends SettlementItBase {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate D3 = LocalDate.of(2026, 12, 3);
    private static final String ADMIN = "COMPANY_ADMIN";

    @BeforeEach
    void clockOnTheThird() {
        today(D3);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private ResultActions close(String registerId, LocalDate periodTo) throws Exception {
        return send(post(BASE + "/cash-registers/{id}/reports", registerId),
                periodTo == null ? "{}" : Map.of("periodTo", periodTo.toString()), FINANCE);
    }

    private JsonNode closed(String registerId, LocalDate periodTo) throws Exception {
        return body(close(registerId, periodTo).andExpect(status().isCreated()));
    }

    private ResultActions reopen(String reportId, String reason, String roles) throws Exception {
        return send(post(BASE + "/cash-reports/{id}/reopen", reportId),
                reason == null ? "{}" : Map.of("reason", reason), roles);
    }

    private JsonNode report(String reportId) throws Exception {
        return body(send(get(BASE + "/cash-reports/{id}", reportId), null, FINANCE).andExpect(status().isOk()));
    }

    private JsonNode register(String id) throws Exception {
        return body(send(get(BASE + "/cash-registers/{id}", id), null, FINANCE).andExpect(status().isOk()));
    }

    private long versionOf(String reportId) {
        return jdbc.queryForObject("SELECT version FROM cash_reports WHERE id = ?::uuid", Long.class, reportId);
    }

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    private static void lineIs(JsonNode line, String date, String number, String in, String out, String balanceAfter) {
        assertThat(line.get("date").asString()).isEqualTo(date);
        assertThat(line.get("number").asString()).isEqualTo(number);
        assertThat(line.get("in").isNull() ? null : line.get("in").asString()).isEqualTo(in);
        assertThat(line.get("out").isNull() ? null : line.get("out").asString()).isEqualTo(out);
        assertThat(line.get("balanceAfter").asString()).isEqualTo(balanceAfter);
    }

    // ------------------------------------------------------------------------------------------ tests

    /** §14.3 in full: the back-dated KW, the report through 02.12, then cancel and storno refused on 03.12. */
    @Test
    void example14_3Complete() throws Exception {
        today(D1);
        String k1 = cashRegister("K1", D1, "1000.00");
        Map<String, Object> kpIn = cash("IN", k1, "1500.00", D1);
        kpIn.put("purpose", "COUNTERPARTY");
        kpIn.put("counterpartyId", counterparty("Hurtownia", null, true, false).toString());
        JsonNode kp = paid(kpIn);
        assertThat(kp.get("number").asString()).isEqualTo("KP/K1/2026/0001");
        Map<String, Object> deposit = cash("OUT", k1, "2000.00", D1);
        deposit.put("purpose", "BANK_DEPOSIT");
        paid(deposit);

        today(D2);
        pay(cash("OUT", k1, "600.00", D2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));
        paid(cash("IN", k1, "250.00", D2));
        assertThat(paid(cash("OUT", k1, "400.00", D1)).get("number").asString()).isEqualTo("KW/K1/2026/0002");
        pay(cash("OUT", k1, "150.00", D1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));

        JsonNode rk = closed(k1, D2);
        assertThat(rk.get("number").asString()).isEqualTo("RK/K1/2026/001");
        assertThat(rk.get("status").asString()).isEqualTo("CLOSED");
        assertThat(rk.get("registerCode").asString()).isEqualTo("K1");
        assertThat(rk.get("periodFrom").asString()).isEqualTo("2026-12-01");
        assertThat(rk.get("periodTo").asString()).isEqualTo("2026-12-02");
        assertThat(rk.get("openingBalance").asString()).isEqualTo("1000.00");
        assertThat(rk.get("totalIn").asString()).isEqualTo("1750.00");
        assertThat(rk.get("totalOut").asString()).isEqualTo("2400.00");
        assertThat(rk.get("closingBalance").asString()).isEqualTo("350.00");
        assertThat(rk.get("documentCount").asInt()).isEqualTo(4);
        assertThat(rk.get("closedAt").asString()).isEqualTo(clock.instant().toString());
        JsonNode lines = rk.get("lines");
        assertThat(lines).hasSize(4);
        lineIs(lines.get(0), "2026-12-01", "KP/K1/2026/0001", "1500.00", null, "2500.00");
        lineIs(lines.get(1), "2026-12-01", "KW/K1/2026/0001", null, "2000.00", "500.00");
        lineIs(lines.get(2), "2026-12-01", "KW/K1/2026/0002", null, "400.00", "100.00");
        lineIs(lines.get(3), "2026-12-02", "KP/K1/2026/0002", "250.00", null, "350.00");
        assertThat(lines.get(0).get("docType").asString()).isEqualTo("KP");
        assertThat(lines.get(0).get("party").asString()).isEqualTo("Hurtownia");

        JsonNode r = register(k1);
        assertThat(r.get("openFrom").asString()).isEqualTo("2026-12-03");
        assertThat(r.get("lastReport").get("number").asString()).isEqualTo("RK/K1/2026/001");
        assertThat(r.get("lastReport").get("closingBalance").asString()).isEqualTo("350.00");
        assertThat(r.get("balance").asString()).isEqualTo("350.00");

        today(D3);
        cancelPayment(id(kp), "pomyłka").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_CANCEL_NOT_ALLOWED"));
        send(post(BASE + "/payment-journal/{id}/storno", id(kp)), Map.of("date", D3.toString(), "reason", "zwrot"),
                FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));
        assertThat(paymentRows()).isEqualTo(4);
        assertThat(settlementSequences()).isEqualTo(5); // KP 2 + KW 2 + RK 1: the refusals took no number
        assertThat(register(k1).get("balance").asString()).isEqualTo("350.00");
        assertThat(auditActions()).contains("REPORT_CLOSED");
    }

    @Test
    void periodToOutsideOpenPeriodIs422() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        close(k1, D1.minusDays(1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_REPORT_PERIOD_INVALID"));
        close(k1, D3.plusDays(1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_REPORT_PERIOD_INVALID"));
        close(k1, null).andExpect(status().isBadRequest());
        closed(k1, D2);
        close(k1, D2).andExpect(status().isUnprocessableContent()) // now before openFrom 03.12
                .andExpect(jsonPath("$.code").value("CASH_REPORT_PERIOD_INVALID"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cash_reports WHERE company_id = ?", Integer.class, seller))
                .isEqualTo(1);
        assertThat(settlementSequences()).isEqualTo(1);
    }

    @Test
    void emptyPeriodReportAllowed() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        JsonNode rk = closed(k1, D3);
        assertThat(rk.get("openingBalance").asString()).isEqualTo("100.00");
        assertThat(rk.get("totalIn").asString()).isEqualTo("0.00");
        assertThat(rk.get("totalOut").asString()).isEqualTo("0.00");
        assertThat(rk.get("closingBalance").asString()).isEqualTo("100.00");
        assertThat(rk.get("documentCount").asInt()).isZero();
        assertThat(rk.get("lines")).isEmpty();
        JsonNode r = register(k1);
        assertThat(r.get("openFrom").asString()).isEqualTo("2026-12-04");
        assertThat(r.get("actions").get("canCloseReport").asBoolean()).isFalse(); // closed through today
    }

    @Test
    void documentInClosedPeriodIs409() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        assertThat(register(k1).get("actions").get("canCloseReport").asBoolean()).isTrue();
        closed(k1, D2);
        pay(cash("IN", k1, "10.00", D2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_DATE_IN_CLOSED_PERIOD"));
        paid(cash("IN", k1, "10.00", D3));
        assertThat(register(k1).get("actions").get("canCloseReport").asBoolean()).isTrue();
    }

    @Test
    void chainHasNoGaps() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        paid(cash("IN", k1, "50.00", D1));
        JsonNode first = closed(k1, D1);
        assertThat(first.get("closingBalance").asString()).isEqualTo("150.00");
        paid(cash("OUT", k1, "20.00", D2));
        paid(cash("IN", k1, "5.00", D3));
        JsonNode second = closed(k1, D3);
        assertThat(second.get("number").asString()).isEqualTo("RK/K1/2026/002");
        assertThat(second.get("periodFrom").asString()).isEqualTo("2026-12-02");
        assertThat(second.get("openingBalance").asString()).isEqualTo(first.get("closingBalance").asString());
        assertThat(second.get("totalIn").asString()).isEqualTo("5.00");
        assertThat(second.get("totalOut").asString()).isEqualTo("20.00");
        assertThat(second.get("closingBalance").asString()).isEqualTo("135.00");

        JsonNode list = body(send(get(BASE + "/cash-registers/{id}/reports?page=0&size=1000", k1), null, FINANCE)
                .andExpect(status().isOk()));
        assertThat(list.get("totalElements").asLong()).isEqualTo(2);
        assertThat(list.get("size").asInt()).isEqualTo(100); // clamped
        assertThat(list.get("content")).extracting(n -> n.get("number").asString())
                .containsExactly("RK/K1/2026/002", "RK/K1/2026/001");
        assertThat(list.get("content").get(0).get("lines").isNull()).isTrue();
        assertThat(register(k1).get("balance").asString()).isEqualTo("135.00");
    }

    /** Decision 11: the re-close updates the same row and keeps its number; totals follow the new period. */
    @Test
    void reopenAddDocumentCloseAgainKeepsNumber() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        paid(cash("IN", k1, "100.00", D1));
        JsonNode rk = closed(k1, D2);
        String rkId = id(rk);
        assertThat(versionOf(rkId)).isZero();
        pay(cash("IN", k1, "30.00", D2)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_DATE_IN_CLOSED_PERIOD"));

        reopen(rkId, null, ADMIN).andExpect(status().isBadRequest());
        reopen(rkId, " ".repeat(3), ADMIN).andExpect(status().isBadRequest());
        JsonNode reopened = body(reopen(rkId, "brakujący KP", ADMIN).andExpect(status().isOk()));
        assertThat(reopened.get("status").asString()).isEqualTo("REOPENED");
        assertThat(reopened.get("reopenReason").asString()).isEqualTo("brakujący KP");
        assertThat(reopened.get("reopenedAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(reopened.get("actions").get("canReopen").asBoolean()).isFalse();
        assertThat(versionOf(rkId)).isEqualTo(1);
        JsonNode r = register(k1);
        assertThat(r.get("openFrom").asString()).isEqualTo("2026-12-01");
        assertThat(r.get("lastReport").get("status").asString()).isEqualTo("REOPENED");

        paid(cash("IN", k1, "30.00", D2)); // its period is open again
        JsonNode again = closed(k1, D3);
        assertThat(id(again)).isEqualTo(rkId);
        assertThat(again.get("number").asString()).isEqualTo("RK/K1/2026/001");
        assertThat(again.get("status").asString()).isEqualTo("CLOSED");
        assertThat(again.get("periodFrom").asString()).isEqualTo("2026-12-01");
        assertThat(again.get("periodTo").asString()).isEqualTo("2026-12-03");
        assertThat(again.get("totalIn").asString()).isEqualTo("130.00");
        assertThat(again.get("closingBalance").asString()).isEqualTo("130.00");
        assertThat(again.get("documentCount").asInt()).isEqualTo(2);
        assertThat(again.get("actions").get("canReopen").asBoolean()).isFalse(); // finance closed it
        assertThat(versionOf(rkId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cash_reports WHERE company_id = ?", Integer.class, seller))
                .isEqualTo(1);
        assertThat(settlementSequences()).isEqualTo(3); // KP 2 + RK 1: the re-close took no number
        assertThat(jdbc.queryForList("SELECT action FROM finance_audit WHERE company_id = ? AND entity_id = ?::uuid"
                + " ORDER BY action", String.class, seller, rkId))
                .containsExactly("REPORT_CLOSED", "REPORT_CLOSED", "REPORT_REOPENED");
        assertThat(jdbc.queryForObject("SELECT details->>'reason' FROM finance_audit WHERE entity_id = ?::uuid"
                + " AND action = 'REPORT_REOPENED'", String.class, rkId)).isEqualTo("brakujący KP");
    }

    @Test
    void reopenNotLatestIs409() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String first = id(closed(k1, D1));
        String second = id(closed(k1, D2));
        assertThat(report(first).get("actions").get("canReopen").asBoolean()).isFalse();
        reopen(first, "błąd", ADMIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REPORT_NOT_LATEST"));
        reopen(second, "błąd", ADMIN).andExpect(status().isOk());
        reopen(second, "znowu", ADMIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REPORT_NOT_LATEST"));
        assertThat(report(first).get("status").asString()).isEqualTo("CLOSED");
    }

    @Test
    void reopenOnlyAdmin403ForFinance() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String rk = id(closed(k1, D2));
        reopen(rk, "błąd", FINANCE).andExpect(status().isForbidden());
        reopen(rk, "błąd", "SALES_MANAGER").andExpect(status().isForbidden());
        assertThat(report(rk).get("actions").get("canReopen").asBoolean()).isFalse(); // finance may not
        JsonNode asAdmin = body(send(get(BASE + "/cash-reports/{id}", rk), null, ADMIN));
        assertThat(asAdmin.get("actions").get("canReopen").asBoolean()).isTrue();
        assertThat(asAdmin.get("lines")).isEmpty();
        reopen(rk, "błąd", ADMIN).andExpect(status().isOk());
    }

    @Test
    void closeOnlyManage403ForSalesManager() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        Map<String, String> in = Map.of("periodTo", D2.toString());
        send(post(BASE + "/cash-registers/{id}/reports", k1), in, "SALES_MANAGER").andExpect(status().isForbidden());
        send(post(BASE + "/cash-registers/{id}/reports", k1), in, "WAREHOUSE_SUPERVISOR")
                .andExpect(status().isForbidden());
        String rk = id(closed(k1, D2));
        send(get(BASE + "/cash-registers/{id}/reports", k1), null, "SALES_MANAGER").andExpect(status().isOk());
        send(get(BASE + "/cash-reports/{id}", rk), null, "WAREHOUSE_SUPERVISOR").andExpect(status().isOk());
        send(get(BASE + "/cash-registers/{id}/reports", k1), null, "WAREHOUSE_OPERATOR")
                .andExpect(status().isForbidden());
        send(get(BASE + "/cash-reports/{id}", rk), null, "PURCHASER").andExpect(status().isForbidden());
        // another company sees nothing
        UUID other = UUID.randomUUID();
        mvc.perform(as(get(BASE + "/cash-reports/{id}", rk), other, FINANCE)).andExpect(status().isNotFound());
        mvc.perform(as(get(BASE + "/cash-registers/{id}/reports", k1), other, FINANCE))
                .andExpect(status().isNotFound());
        mvc.perform(as(post(BASE + "/cash-registers/{id}/reports", k1), other, FINANCE)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"periodTo\":\"2026-12-03\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post(BASE + "/cash-reports/{id}/reopen", rk), other, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void linesShowCancelledWithoutAmountsAndRunningBalance() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        paid(cash("IN", k1, "50.00", D1));
        String kw = id(paid(cash("OUT", k1, "30.00", D1)));
        cancelPayment(kw, "pomyłka").andExpect(status().isOk());
        Map<String, Object> kp = cash("IN", k1, "20.00", D2);
        kp.put("partyName", "Jan Kowalski");
        paid(kp);
        JsonNode rk = closed(k1, D2);
        assertThat(rk.get("documentCount").asInt()).isEqualTo(3);
        assertThat(rk.get("totalIn").asString()).isEqualTo("70.00");
        assertThat(rk.get("totalOut").asString()).isEqualTo("0.00");
        assertThat(rk.get("closingBalance").asString()).isEqualTo("170.00");
        JsonNode lines = report(id(rk)).get("lines");
        assertThat(lines).hasSize(3);
        lineIs(lines.get(0), "2026-12-01", "KP/K1/2026/0001", "50.00", null, "150.00");
        lineIs(lines.get(1), "2026-12-01", "KW/K1/2026/0001", null, null, "150.00");
        assertThat(lines.get(1).get("cancelled").asBoolean()).isTrue();
        assertThat(lines.get(1).get("docType").asString()).isEqualTo("KW");
        lineIs(lines.get(2), "2026-12-02", "KP/K1/2026/0002", "20.00", null, "170.00");
        assertThat(lines.get(2).get("cancelled").asBoolean()).isFalse();
        assertThat(lines.get(2).get("party").asString()).isEqualTo("Jan Kowalski");
        assertThat(lines.get(2).get("description").asString()).isEqualTo("Dokument testowy");
    }

    @Test
    void archiveRefusedWhileReopened() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String rk = id(closed(k1, D3));
        reopen(rk, "sprawdzenie", ADMIN).andExpect(status().isOk());
        assertThat(register(k1).get("actions").get("canArchive").asBoolean()).isFalse();
        send(post(BASE + "/cash-registers/{id}/archive", k1), null, FINANCE).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_PERIOD_OPEN"));
        closed(k1, D3);
        assertThat(register(k1).get("actions").get("canArchive").asBoolean()).isTrue();
        send(post(BASE + "/cash-registers/{id}/archive", k1), null, FINANCE).andExpect(status().isOk());
        close(k1, D3).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
        reopen(rk, "po archiwizacji", ADMIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
    }

    /**
     * A close through 02.12 and a KP dated 02.12 race; both block on the company lock first, and both orders are pinned
     * ({@code overlappingInOrder} queues them in a chosen order). Close first: the KP finds its day closed (409
     * {@code CASH_DATE_IN_CLOSED_PERIOD}) and the report holds only the earlier KP. KP first: the report includes it.
     * The reconciliation (M4/M5) runs after the test over both registers.
     */
    @Test
    void closeConcurrentWithBackdatedKp() throws Exception {
        // close wins
        String k1 = cashRegister("K1", D1, "0.00");
        paid(cash("IN", k1, "100.00", D1));
        Map<String, Object> kp1 = cash("IN", k1, "10.00", D2);
        List<Callable<MockHttpServletResponse>> closeFirst = new ArrayList<>();
        closeFirst.add(() -> close(k1, D2).andReturn().getResponse());
        closeFirst.add(() -> pay(kp1).andReturn().getResponse());
        List<MockHttpServletResponse> r = overlappingInOrder(closeFirst);
        assertThat(r.get(0).getStatus()).isEqualTo(201);
        assertThat(r.get(1).getStatus()).isEqualTo(409);
        assertThat(json.readTree(r.get(1).getContentAsString()).get("code").asString())
                .isEqualTo("CASH_DATE_IN_CLOSED_PERIOD");
        JsonNode rk1 = json.readTree(r.get(0).getContentAsString());
        assertThat(rk1.get("totalIn").asString()).isEqualTo("100.00");
        assertThat(rk1.get("documentCount").asInt()).isEqualTo(1);
        assertThat(rk1.get("closingBalance").asString()).isEqualTo(register(k1).get("balance").asString());

        // KP wins
        String k2 = cashRegister("K2", D1, "0.00");
        paid(cash("IN", k2, "100.00", D1));
        Map<String, Object> kp2 = cash("IN", k2, "10.00", D2);
        List<Callable<MockHttpServletResponse>> kpFirst = new ArrayList<>();
        kpFirst.add(() -> pay(kp2).andReturn().getResponse());
        kpFirst.add(() -> close(k2, D2).andReturn().getResponse());
        r = overlappingInOrder(kpFirst);
        assertThat(r.get(0).getStatus()).isEqualTo(201);
        assertThat(r.get(1).getStatus()).isEqualTo(201);
        JsonNode rk2 = json.readTree(r.get(1).getContentAsString());
        assertThat(rk2.get("totalIn").asString()).isEqualTo("110.00");
        assertThat(rk2.get("documentCount").asInt()).isEqualTo(2);
        assertThat(rk2.get("closingBalance").asString()).isEqualTo(register(k2).get("balance").asString());
        assertThat(paymentRows()).isEqualTo(3);
    }

    /** Re-close of a reopened report that is not the first: it opens with the previous report's closing (decision 12). */
    @Test
    void reopenSecondReportCloseAgainOpensWithPreviousClosing() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        paid(cash("IN", k1, "50.00", D1));
        JsonNode first = closed(k1, D1); // closing 150.00
        paid(cash("OUT", k1, "20.00", D2));
        String second = id(closed(k1, D2)); // 150 - 20 = 130
        reopen(second, "korekta", ADMIN).andExpect(status().isOk());
        assertThat(register(k1).get("openFrom").asString()).isEqualTo("2026-12-02");
        pay(cash("IN", k1, "1.00", D1)).andExpect(status().isConflict()) // the first report stays closed
                .andExpect(jsonPath("$.code").value("CASH_DATE_IN_CLOSED_PERIOD"));
        paid(cash("IN", k1, "7.00", D2));
        paid(cash("IN", k1, "3.00", D3));

        JsonNode again = closed(k1, D3);

        assertThat(id(again)).isEqualTo(second);
        assertThat(again.get("number").asString()).isEqualTo("RK/K1/2026/002");
        assertThat(again.get("periodFrom").asString()).isEqualTo("2026-12-02");
        assertThat(again.get("openingBalance").asString()).isEqualTo(first.get("closingBalance").asString());
        assertThat(again.get("totalIn").asString()).isEqualTo("10.00");
        assertThat(again.get("totalOut").asString()).isEqualTo("20.00");
        assertThat(again.get("closingBalance").asString()).isEqualTo("140.00");
        assertThat(again.get("documentCount").asInt()).isEqualTo(3);
        JsonNode lines = again.get("lines");
        lineIs(lines.get(0), "2026-12-02", "KP/K1/2026/0002", "7.00", null, "157.00");
        lineIs(lines.get(1), "2026-12-02", "KW/K1/2026/0001", null, "20.00", "137.00");
        lineIs(lines.get(2), "2026-12-03", "KP/K1/2026/0003", "3.00", null, "140.00");
        assertThat(register(k1).get("balance").asString()).isEqualTo("140.00");
    }
}
