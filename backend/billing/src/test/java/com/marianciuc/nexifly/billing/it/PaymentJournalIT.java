package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** The payment journal (spec §5.4, §5.6, §7.2, example §14.3) through the API on the real schema. */
@Tag("integration")
class PaymentJournalIT extends SettlementItBase {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate D7 = LocalDate.of(2026, 12, 7);

    @BeforeEach
    void clockOnTheSeventh() {
        today(D7);
    }

    private JsonNode register(String id) throws Exception {
        return body(send(get(BASE + "/cash-registers/{id}", id), null, FINANCE).andExpect(status().isOk()));
    }

    private static DomainException down() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, "inventory down");
    }

    @Test
    void kpAndKwNumberedPerRegisterAndYear() throws Exception {
        String k1 = cashRegister("K1", D1, "1000.00");
        String k2 = cashRegister("K2", D1, "0.00");
        JsonNode kp1 = paid(cash("IN", k1, "100.00", D7));
        JsonNode kp2 = paid(cash("IN", k2, "100.00", D7));
        JsonNode kw1 = paid(cash("OUT", k1, "50.00", D7));
        assertThat(kp1.get("number").asString()).isEqualTo("KP/K1/2026/0001");
        assertThat(kp2.get("number").asString()).isEqualTo("KP/K2/2026/0001");
        assertThat(kw1.get("number").asString()).isEqualTo("KW/K1/2026/0001");
        assertThat(kp1.get("docType").asString()).isEqualTo("KP");
        assertThat(kw1.get("docType").asString()).isEqualTo("KW");
        assertThat(kw1.get("status").asString()).isEqualTo("POSTED");
        assertThat(kw1.get("register").get("code").asString()).isEqualTo("K1");
        assertThat(kw1.get("amount").asString()).isEqualTo("50.00");
        assertThat(kw1.get("unallocated").asString()).isEqualTo("0.00"); // purpose OTHER: never allocatable
        assertThat(kw1.get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(kw1.get("actions").get("canStorno").asBoolean()).isFalse();
        assertThat(kw1.get("actions").get("canPrint").asBoolean()).isTrue();
        assertThat(kw1.get("createdAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(register(k1).get("balance").asString()).isEqualTo("1050.00");
        assertThat(auditActions()).contains("PAYMENT_POSTED");
    }

    /** 2026-12-31 23:30 UTC is 2027-01-01 00:30 in Warsaw: "today" is in 2027, and so is the number of a KP dated today. */
    @Test
    void documentEnteredAfterMidnightUtcTakesWarsawYear() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        clock.set(Instant.parse("2026-12-31T23:30:00Z"));
        JsonNode today = paid(cash("IN", k1, "10.00", LocalDate.of(2027, 1, 1)));
        JsonNode lastYear = paid(cash("IN", k1, "10.00", LocalDate.of(2026, 12, 31)));
        assertThat(today.get("number").asString()).isEqualTo("KP/K1/2027/0001");
        assertThat(today.get("date").asString()).isEqualTo("2027-01-01");
        assertThat(lastYear.get("number").asString()).isEqualTo("KP/K1/2026/0001");
        pay(cash("IN", k1, "10.00", LocalDate.of(2027, 1, 2)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_DATE_INVALID"));
    }

    @Test
    void bankPaymentGetsPbNumber() throws Exception {
        UUID party = counterparty("Hurtownia Bałtyk", "5833012343", true, false);
        Map<String, Object> in = transfer("IN", party, "1230.00", D2);
        in.put("bankReference", " OP/123 ");
        in.put("splitPayment", true);
        JsonNode p = body(pay(in).andExpect(status().isCreated()));
        assertThat(p.get("number").asString()).isEqualTo("PB/2026/00001");
        assertThat(p.get("docType").isNull()).isTrue();
        assertThat(p.get("register").isNull()).isTrue();
        assertThat(p.get("counterparty").get("name").asString()).isEqualTo("Hurtownia Bałtyk");
        assertThat(p.get("counterparty").get("nip").asString()).isEqualTo("5833012343");
        assertThat(p.get("bankReference").asString()).isEqualTo("OP/123");
        assertThat(p.get("splitPayment").asBoolean()).isTrue();
        assertThat(p.get("actions").get("canAllocate").asBoolean()).isTrue();
        assertThat(p.get("actions").get("canPrint").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT counterparty_address FROM payment_entries WHERE id = ?::uuid",
                String.class, p.get("id").asString())).isEqualTo("ul. Długa 5, 80-001 Gdańsk");
        Map<String, Object> card = transfer("OUT", party, "5.00", D7);
        card.put("method", "CARD");
        assertThat(paid(card).get("number").asString()).isEqualTo("PB/2026/00002");
    }

    /** Spec §14.3 up to the refused backdated withdrawal: no day may end below zero, whatever the final balance. */
    @Test
    void example14_3UpToTheRefusedBackdatedWithdrawal() throws Exception {
        today(D1);
        String k1 = cashRegister("K1", D1, "1000.00");
        Map<String, Object> kp = cash("IN", k1, "1500.00", D1);
        kp.put("purpose", "COUNTERPARTY");
        kp.put("counterpartyId", counterparty("Hurtownia", null, true, false).toString());
        assertThat(paid(kp).get("number").asString()).isEqualTo("KP/K1/2026/0001");
        Map<String, Object> deposit = cash("OUT", k1, "2000.00", D1);
        deposit.put("purpose", "BANK_DEPOSIT");
        assertThat(paid(deposit).get("number").asString()).isEqualTo("KW/K1/2026/0001");
        assertThat(register(k1).get("balance").asString()).isEqualTo("500.00");

        today(D2);
        pay(cash("OUT", k1, "600.00", D2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));
        paid(cash("IN", k1, "250.00", D2));
        assertThat(paid(cash("OUT", k1, "400.00", D1)).get("number").asString()).isEqualTo("KW/K1/2026/0002");
        JsonNode refused = body(pay(cash("OUT", k1, "150.00", D1)).andExpect(status().isConflict()));
        assertThat(refused.get("code").asString()).isEqualTo("CASH_INSUFFICIENT_FUNDS");
        assertThat(refused.get("detail").asString()).contains("2026-12-01").contains("-50.00");
        JsonNode r = register(k1);
        assertThat(r.get("balance").asString()).isEqualTo("350.00");
        assertThat(r.get("today").get("in").asString()).isEqualTo("250.00");
        assertThat(r.get("documentCount").asLong()).isEqualTo(4);
        assertThat(settlementSequences()).isEqualTo(4); // KP 2 + KW 2: refusals took no number
    }

    @Test
    void dateBeforeOpeningOrFutureIs422() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        pay(cash("IN", k1, "10.00", LocalDate.of(2026, 11, 30)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_DATE_INVALID"));
        pay(cash("IN", k1, "10.00", D7.plusDays(1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_DATE_INVALID"));
        pay(cash("IN", k1, "10.00", LocalDate.of(1, 1, 1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_DATE_INVALID"));
        UUID party = counterparty("Hurt", null, true, false);
        pay(transfer("IN", party, "10.00", D7.plusDays(1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("date"));
        pay(transfer("IN", party, "10.00", LocalDate.of(1999, 12, 31)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("date"));
        Map<String, Object> mixed = cash("IN", k1, "10.00", D7);
        mixed.put("method", "CARD");
        mixed.put("bankReference", "X");
        pay(mixed).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"))
                .andExpect(jsonPath("$.errors.length()").value(2));
        assertThat(paymentRows()).isZero();
    }

    /** A planted closed report (Task 6 closes them through the API): its days take no new document and no cancel. */
    @Test
    void closedPeriodRefusesDocumentsAndCancel() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        JsonNode kp = paid(cash("IN", k1, "100.00", D1));
        jdbc.update("""
                INSERT INTO cash_reports (id, company_id, register_id, number, period_from, period_to, opening_balance,
                                          total_in, total_out, closing_balance, document_count, status, closed_at)
                VALUES (?, ?, ?::uuid, 'RK/K1/2026/001', ?, ?, 0, 100, 0, 100, 1, 'CLOSED', now())""",
                UUID.randomUUID(), seller, k1, D1, D2);
        JsonNode r = register(k1);
        assertThat(r.get("openFrom").asString()).isEqualTo("2026-12-03");
        assertThat(r.get("lastReport").get("number").asString()).isEqualTo("RK/K1/2026/001");
        pay(cash("IN", k1, "10.00", D2))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_DATE_IN_CLOSED_PERIOD"));
        cancelPayment(kp.get("id").asString(), "pomyłka")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_CANCEL_NOT_ALLOWED"));
        JsonNode view = body(send(get(BASE + "/payment-journal/{id}", kp.get("id").asString()), null, FINANCE));
        assertThat(view.get("actions").get("canCancel").asBoolean()).isFalse();
        assertThat(view.get("actions").get("canStorno").asBoolean()).isTrue();
        // the open period starts with the report's closing balance: 100.00 may leave, 100.01 may not
        pay(cash("OUT", k1, "100.01", D7)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));
        paid(cash("OUT", k1, "100.00", D7));
        send(post(BASE + "/cash-registers/{id}/archive", k1), null, FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_PERIOD_OPEN"));
    }

    @Test
    void cancelKpChecksFunds() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String kp = paid(cash("IN", k1, "500.00", D2)).get("id").asString();
        String kw = paid(cash("OUT", k1, "400.00", D7)).get("id").asString();
        cancelPayment(kp, "pomyłka")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_INSUFFICIENT_FUNDS"));
        cancelPayment(kw, "pomyłka").andExpect(status().isOk());
        assertThat(register(k1).get("balance").asString()).isEqualTo("500.00");
        cancelPayment(kp, "pomyłka").andExpect(status().isOk());
        assertThat(register(k1).get("balance").asString()).isEqualTo("0.00");
    }

    /**
     * Cancelling a back-dated KP checks every later day, not the final balance: opening 0, KP 500 (day 2), KW 400
     * (day 3), KP 1000 (today); without the KP day 3 would end at -400.00 although the register would hold 600.00.
     */
    @Test
    void cancelOfBackdatedKpChecksEveryLaterDay() throws Exception {
        LocalDate opened = D7.minusDays(6);
        LocalDate day2 = D7.minusDays(5);
        LocalDate day3 = D7.minusDays(4);
        String k1 = cashRegister("K1", opened, "0.00");
        String kp = paid(cash("IN", k1, "500.00", day2)).get("id").asString();
        paid(cash("OUT", k1, "400.00", day3));
        paid(cash("IN", k1, "1000.00", D7));
        JsonNode refused = body(cancelPayment(kp, "pomyłka").andExpect(status().isConflict()));
        assertThat(refused.get("code").asString()).isEqualTo("CASH_INSUFFICIENT_FUNDS");
        assertThat(refused.get("detail").asString()).contains(day3.toString()).contains("-400.00");
        JsonNode r = register(k1);
        assertThat(r.get("balance").asString()).isEqualTo("1100.00");
        assertThat(body(send(get(BASE + "/payment-journal/{id}", kp), null, FINANCE)).get("status").asString())
                .isEqualTo("POSTED");
    }

    @Test
    void cancelKeepsNumberNeedsReasonAndOnlyOnce() throws Exception {
        UUID party = counterparty("Hurt", null, true, false);
        JsonNode p = paid(transfer("IN", party, "10.00", D7));
        String id = p.get("id").asString();
        cancelPayment(id, "   ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        send(post(BASE + "/payment-journal/{id}/cancel", id), null, FINANCE).andExpect(status().isBadRequest());
        cancelPayment(id, "x".repeat(256)).andExpect(status().isBadRequest());
        JsonNode c = body(cancelPayment(id, " zły kontrahent ").andExpect(status().isOk()));
        assertThat(c.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(c.get("number").asString()).isEqualTo(p.get("number").asString());
        assertThat(c.get("cancelReason").asString()).isEqualTo("zły kontrahent");
        assertThat(c.get("cancelledAt").asString()).isNotBlank();
        assertThat(c.get("unallocated").asString()).isEqualTo("0.00");
        assertThat(c.get("actions").get("canCancel").asBoolean()).isFalse();
        cancelPayment(id, "znowu")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_POSTED"));
        assertThat(auditActions()).containsExactly("PAYMENT_CANCELLED", "PAYMENT_POSTED");
        assertThat(paid(transfer("IN", party, "10.00", D7)).get("number").asString()).isEqualTo("PB/2026/00002");
    }

    @Test
    void duplicateBankReferenceIs409AllowedAfterCancel() throws Exception {
        UUID party = counterparty("Hurt", null, true, false);
        Map<String, Object> in = transfer("IN", party, "10.00", D7);
        in.put("bankReference", "R-1");
        String first = paid(in).get("id").asString();
        pay(in).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_DUPLICATE_REFERENCE"));
        cancelPayment(first, "zdublowany").andExpect(status().isOk());
        pay(in).andExpect(status().isCreated());
        // the unique index is the second line behind the check
        Integer live = jdbc.queryForObject("SELECT count(*) FROM payment_entries WHERE company_id = ? AND bank_reference = 'R-1'"
                + " AND status = 'POSTED'", Integer.class, seller);
        assertThat(live).isEqualTo(1);
    }

    @Test
    void cashLimitWarningNeedsAcknowledgement() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        Map<String, Object> in = cash("IN", k1, "15000.01", D7);
        in.put("purpose", "COUNTERPARTY");
        in.put("counterpartyId", counterparty("Firma z NIP", "5260250995", true, false).toString());
        JsonNode refused = body(pay(in).andExpect(status().isUnprocessableContent()));
        assertThat(refused.get("code").asString()).isEqualTo("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED");
        assertThat(refused.get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");
        assertThat(paymentRows()).isZero();
        assertThat(settlementSequences()).isZero();

        in.put("acknowledgedWarnings", List.of("CASH_LIMIT"));
        JsonNode p = body(pay(in).andExpect(status().isCreated()));
        assertThat(p.get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");
        assertThat(auditActions()).contains("WARNINGS_ACKNOWLEDGED");
        // 15000.00 is not above the limit; a person without NIP raises nothing
        Map<String, Object> exact = cash("IN", k1, "15000.00", D7);
        exact.put("purpose", "COUNTERPARTY");
        exact.put("counterpartyId", in.get("counterpartyId"));
        assertThat(paid(exact).get("warnings").size()).isZero();
        Map<String, Object> person = cash("IN", k1, "20000.00", D7);
        person.put("purpose", "COUNTERPARTY");
        person.put("counterpartyId", counterparty("Jan Kowalski", null, true, false).toString());
        assertThat(paid(person).get("warnings").size()).isZero();
    }

    @Test
    void unknownCounterpartyIs422() throws Exception {
        pay(transfer("IN", UUID.randomUUID(), "10.00", D7))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_COUNTERPARTY_UNKNOWN"));
        UUID archived = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(archived))).thenReturn(Optional.of(new CounterpartyData(archived,
                "Stara firma", null, null, null, null, null, "PL", true, false, "ARCHIVED", 14)));
        pay(transfer("IN", archived, "10.00", D7))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_COUNTERPARTY_UNKNOWN"));
        assertThat(paymentRows()).isZero();
        Map<String, Object> nullWarning = transfer("IN", UUID.randomUUID(), "10.00", D7);
        nullWarning.put("acknowledgedWarnings", java.util.Arrays.asList((Object) null));
        pay(nullWarning).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("acknowledgedWarnings"));
    }

    @Test
    void inventoryDownUsesSnapshotOrIs503AndConsumesNoNumber() throws Exception {
        UUID known = counterparty("Znana", "5260250995", true, false);
        paid(transfer("IN", known, "10.00", D7));
        UUID unknown = UUID.randomUUID();
        when(refs.counterparty(eq(seller), any())).thenThrow(down());

        JsonNode p = paid(transfer("IN", known, "20.00", D7));
        assertThat(p.get("counterparty").get("name").asString()).isEqualTo("Znana");
        assertThat(p.get("number").asString()).isEqualTo("PB/2026/00002");
        pay(transfer("IN", unknown, "30.00", D7))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(paymentRows()).isEqualTo(2);
        assertThat(settlementSequences()).isEqualTo(2);
    }

    /** inventory archived the counterparty while it was up; when it is down the stale snapshot is accepted. */
    @Test
    void archivedCounterpartyWithStaleSnapshotIsAccepted() throws Exception {
        UUID archived = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(archived))).thenReturn(Optional.of(new CounterpartyData(archived,
                "Stara firma", null, null, null, null, null, "PL", true, false, "ARCHIVED", 14)));
        pay(transfer("IN", archived, "10.00", D7))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_COUNTERPARTY_UNKNOWN"));
        when(refs.counterparty(eq(seller), eq(archived))).thenThrow(down());
        JsonNode p = paid(transfer("IN", archived, "10.00", D7));
        assertThat(p.get("counterparty").get("name").asString()).isEqualTo("Stara firma");
        assertThat(paymentRows()).isEqualTo(1);
    }

    @Test
    void amountsAreValidatedAsTextBeforeParsing() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        UUID party = counterparty("Hurt", null, true, false);
        for (String amount : new String[] {"1e3", "0E-999999999", "0.001", "-5", "12345678901234.00", " 1 000", "0",
                "", "abc"}) {
            pay(cash("IN", k1, amount, D7)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            pay(transfer("IN", party, amount, D7)).andExpect(status().isBadRequest());
        }
        Map<String, Object> missing = cash("IN", k1, "1.00", D7);
        missing.remove("amount");
        pay(missing).andExpect(status().isBadRequest());
        assertThat(paymentRows()).isZero();
        assertThat(settlementSequences()).isZero();
        assertThat(register(k1).get("balance").asString()).isEqualTo("100.00");
    }

    @Test
    void sameIdempotencyKeyCreatesOneKp() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String key = "kp-" + UUID.randomUUID();
        Map<String, Object> in = cash("IN", k1, "10.00", D7);
        MockHttpServletRequestBuilder first = post(BASE + "/payment-journal").header("Idempotency-Key", key);
        JsonNode a = body(send(first, in, FINANCE).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed")));
        MockHttpServletRequestBuilder again = post(BASE + "/payment-journal").header("Idempotency-Key", key);
        JsonNode b = body(send(again, in, FINANCE).andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true")));
        assertThat(b.get("number").asString()).isEqualTo(a.get("number").asString()).isEqualTo("KP/K1/2026/0001");
        assertThat(paymentRows()).isEqualTo(1);
        assertThat(register(k1).get("balance").asString()).isEqualTo("10.00");
    }

    private JsonNode list(String query) throws Exception {
        return body(send(get(BASE + "/payment-journal" + query), null, "SALES_MANAGER").andExpect(status().isOk()));
    }

    private static List<String> numbers(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.get("content").forEach(n -> out.add(n.get("number").asString()));
        return out;
    }

    @Test
    void listFiltersPagesAndCsv() throws Exception {
        String k1 = cashRegister("K1", D1, "1000.00");
        String k2 = cashRegister("K2", D1, "0.00");
        UUID party = counterparty("Hurtownia Bałtyk", "5833012343", true, false);
        paid(cash("IN", k1, "1500.00", D1));                                   // KP/K1/2026/0001
        paid(cash("OUT", k1, "200.00", D2));                                   // KW/K1/2026/0001
        paid(cash("IN", k2, "30.00", D2));                                     // KP/K2/2026/0001
        Map<String, Object> t = transfer("IN", party, "1230.50", LocalDate.of(2026, 12, 3));
        t.put("bankReference", "OP-777; \"x\"");
        paid(t);                                                               // PB/2026/00001
        Map<String, Object> card = transfer("OUT", party, "=5", D7);
        card.put("amount", "5.00");
        card.put("method", "CARD");
        card.put("description", "=HYPERLINK(1)");
        String cancelled = paid(card).get("id").asString();                    // PB/2026/00002
        cancelPayment(cancelled, "pomyłka").andExpect(status().isOk());

        JsonNode all = list("");
        assertThat(all.get("totalElements").asLong()).isEqualTo(5);
        assertThat(numbers(all)).containsExactly("PB/2026/00002", "PB/2026/00001", "KW/K1/2026/0001",
                "KP/K2/2026/0001", "KP/K1/2026/0001");
        JsonNode first = all.get("content").get(4);
        assertThat(first.get("registerCode").asString()).isEqualTo("K1");
        assertThat(first.get("docType").asString()).isEqualTo("KP");
        assertThat(all.get("content").get(1).get("counterpartyName").asString()).isEqualTo("Hurtownia Bałtyk");
        assertThat(all.get("content").get(1).get("registerCode").isNull()).isTrue();

        assertThat(numbers(list("?from=2026-12-02&to=2026-12-03"))).containsExactly("PB/2026/00001",
                "KW/K1/2026/0001", "KP/K2/2026/0001");
        assertThat(numbers(list("?direction=OUT"))).containsExactly("PB/2026/00002", "KW/K1/2026/0001");
        assertThat(numbers(list("?method=CASH&direction=IN"))).containsExactly("KP/K2/2026/0001", "KP/K1/2026/0001");
        assertThat(numbers(list("?registerId=" + k2))).containsExactly("KP/K2/2026/0001");
        assertThat(numbers(list("?counterpartyId=" + party))).containsExactly("PB/2026/00002", "PB/2026/00001");
        assertThat(numbers(list("?status=CANCELLED"))).containsExactly("PB/2026/00002");
        assertThat(numbers(list("?unallocatedOnly=true&method=BANK_TRANSFER"))).containsExactly("PB/2026/00001");
        // cash documents of purpose OTHER can never be allocated: not "unallocated", 0.00 in the list
        assertThat(numbers(list("?unallocatedOnly=true"))).containsExactly("PB/2026/00001");
        assertThat(all.get("content").get(4).get("unallocated").asString()).isEqualTo("0.00");
        assertThat(all.get("content").get(1).get("unallocated").asString()).isEqualTo("1230.50");
        assertThat(numbers(list("?q=BAŁTYK"))).containsExactly("PB/2026/00002", "PB/2026/00001");
        assertThat(numbers(list("?q=op-777"))).containsExactly("PB/2026/00001");
        assertThat(numbers(list("?q=%"))).isEmpty(); // the template encodes it: a literal %, not a wildcard
        JsonNode paged = list("?size=2&page=1");
        assertThat(numbers(paged)).containsExactly("KW/K1/2026/0001", "KP/K2/2026/0001");
        assertThat(paged.get("totalPages").asInt()).isEqualTo(3);
        assertThat(list("?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(list("?size=0").get("size").asInt()).isEqualTo(1);
        send(get(BASE + "/payment-journal?direction=UP"), null, FINANCE).andExpect(status().isBadRequest());
        send(get(BASE + "/payment-journal?status=DRAFT"), null, FINANCE).andExpect(status().isBadRequest());
        send(get(BASE + "/payment-journal?from=2026-12-05&to=2026-12-01"), null, FINANCE)
                .andExpect(status().isBadRequest());
        send(get(BASE + "/payment-journal?format=xml"), null, FINANCE).andExpect(status().isBadRequest());
        send(get(BASE + "/payment-journal?q=" + "a".repeat(101)), null, FINANCE).andExpect(status().isBadRequest());

        MockHttpServletResponse csv = send(get(BASE + "/payment-journal?format=csv"), null, "SALES_MANAGER")
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Export-Truncated"))
                .andReturn().getResponse();
        assertThat(csv.getContentType()).startsWith("text/csv");
        assertThat(csv.getHeader("Content-Disposition")).contains("platnosci_wszystkie_dzis.csv");
        byte[] bytes = csv.getContentAsByteArray();
        assertThat(bytes).startsWith(0xEF, 0xBB, 0xBF);
        String text = new String(bytes, StandardCharsets.UTF_8).substring(1);
        String[] lines = text.split("\r\n");
        assertThat(lines).hasSize(6);
        assertThat(lines[0]).startsWith("number;date;docType;direction;method;purpose;status;amount;");
        assertThat(text).contains("KP/K1/2026/0001;2026-12-01;KP;IN;CASH;OTHER;POSTED;1500.00;0.00;0.00;K1;")
                .contains("PB/2026/00001;2026-12-03;;IN;BANK_TRANSFER;COUNTERPARTY;POSTED;1230.50;0.00;1230.50;;")
                .contains(";1230.50;")
                .contains("\"OP-777; \"\"x\"\"\"")
                .contains("'=HYPERLINK(1)");
        MockHttpServletResponse ranged = send(get(BASE + "/payment-journal?format=csv&from=2026-12-01&to=2026-12-02"),
                null, FINANCE).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(ranged.getHeader("Content-Disposition")).contains("platnosci_2026-12-01_2026-12-02.csv");
        assertThat(new String(ranged.getContentAsByteArray(), StandardCharsets.UTF_8).split("\r\n")).hasSize(4);
    }

    @Test
    void listUsesConstantStatementCount() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        String k2 = cashRegister("K2", D1, "0.00");
        UUID party = counterparty("Hurt", null, true, false);
        paid(cash("IN", k1, "1.00", D7));
        int one = statements.count(() -> listQuietly());
        for (int i = 0; i < 19; i++) {
            paid(i % 3 == 0 ? transfer("IN", party, "1.00", D7) : cash("IN", i % 2 == 0 ? k1 : k2, "1.00", D7));
        }
        int twenty = statements.count(() -> listQuietly());
        assertThat(list("").get("content").size()).isEqualTo(20);
        assertThat(twenty).isEqualTo(one);
    }

    private void listQuietly() {
        try {
            send(get(BASE + "/payment-journal?size=100"), null, FINANCE).andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void foreignRegisterAndPaymentAre404() throws Exception {
        UUID other = UUID.randomUUID();
        String foreignRegister = body(mvc.perform(as(post(BASE + "/cash-registers"), other, FINANCE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"K9\",\"name\":\"Obca\",\"openingDate\":\"2026-12-01\",\"openingBalance\":\"100\"}"))
                .andExpect(status().isCreated())).get("id").asString();
        String foreignPayment = body(mvc.perform(as(post(BASE + "/payment-journal"), other, FINANCE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(cash("IN", foreignRegister, "5.00", D7))))
                .andExpect(status().isCreated())).get("id").asString();

        pay(cash("IN", foreignRegister, "5.00", D7)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        send(get(BASE + "/cash-registers/{id}", foreignRegister), null, FINANCE).andExpect(status().isNotFound());
        send(put(BASE + "/cash-registers/{id}", foreignRegister),
                "{\"code\":\"K9\",\"name\":\"X\",\"openingDate\":\"2026-12-01\",\"openingBalance\":\"0\"}", FINANCE)
                .andExpect(status().isNotFound());
        send(post(BASE + "/cash-registers/{id}/archive", foreignRegister), null, FINANCE).andExpect(status().isNotFound());
        send(get(BASE + "/payment-journal/{id}", foreignPayment), null, FINANCE).andExpect(status().isNotFound());
        cancelPayment(foreignPayment, "cudze").andExpect(status().isNotFound());
        assertThat(list("").get("totalElements").asLong()).isZero();
        assertThat(list("?registerId=" + foreignRegister).get("totalElements").asLong()).isZero();
        assertThat(body(send(get(BASE + "/cash-registers"), null, FINANCE))).isEmpty();
        Integer foreignStatus = jdbc.queryForObject("SELECT count(*) FROM payment_entries WHERE id = ?::uuid"
                + " AND status = 'POSTED'", Integer.class, foreignPayment);
        assertThat(foreignStatus).isEqualTo(1);
    }

    @Test
    void operatorIs403OnEveryRegisterAndJournalEndpoint() throws Exception {
        String k1 = cashRegister("K1", D1, "100.00");
        String p = paid(cash("IN", k1, "5.00", D7)).get("id").asString();
        String registerJson = "{\"code\":\"K1\",\"name\":\"X\",\"openingDate\":\"2026-12-01\",\"openingBalance\":\"0\"}";
        for (String role : new String[] {"WAREHOUSE_OPERATOR", "PURCHASER"}) {
            send(get(BASE + "/cash-registers"), null, role).andExpect(status().isForbidden());
            send(post(BASE + "/cash-registers"), registerJson, role).andExpect(status().isForbidden());
            send(get(BASE + "/cash-registers/{id}", k1), null, role).andExpect(status().isForbidden());
            send(put(BASE + "/cash-registers/{id}", k1), registerJson, role).andExpect(status().isForbidden());
            send(post(BASE + "/cash-registers/{id}/archive", k1), null, role).andExpect(status().isForbidden());
            send(get(BASE + "/payment-journal"), null, role).andExpect(status().isForbidden());
            send(get(BASE + "/payment-journal?format=csv"), null, role).andExpect(status().isForbidden());
            send(post(BASE + "/payment-journal"), cash("IN", k1, "1.00", D7), role).andExpect(status().isForbidden());
            send(get(BASE + "/payment-journal/{id}", p), null, role).andExpect(status().isForbidden());
            send(post(BASE + "/payment-journal/{id}/cancel", p), Map.of("reason", "x"), role)
                    .andExpect(status().isForbidden());
        }
        // the sibling endpoints share one gate: every READ role reads all of them, every OPERATE role posts and cancels
        for (String role : new String[] {"COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER", "WAREHOUSE_SUPERVISOR"}) {
            send(get(BASE + "/cash-registers"), null, role).andExpect(status().isOk());
            send(get(BASE + "/cash-registers/{id}", k1), null, role).andExpect(status().isOk());
            send(get(BASE + "/payment-journal"), null, role).andExpect(status().isOk());
            send(get(BASE + "/payment-journal?format=csv"), null, role).andExpect(status().isOk());
            send(get(BASE + "/payment-journal/{id}", p), null, role).andExpect(status().isOk());
            String id = body(send(post(BASE + "/payment-journal"), cash("IN", k1, "1.00", D7), role)
                    .andExpect(status().isCreated())).get("id").asString();
            send(post(BASE + "/payment-journal/{id}/cancel", id), Map.of("reason", "x"), role)
                    .andExpect(status().isOk());
        }
        assertThat(paymentRows()).isEqualTo(5);
    }
}
