package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Xml;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.w3c.dom.Document;
import tools.jackson.databind.JsonNode;

/**
 * An advance invoice (ZAL) issued from a payment (WS-4 spec §5.8.1, plan decisions 4–6, example §14.1): an existing IN
 * payment of the buyer or a new one registered with it (KP for cash), its whole gross allocated at once; a refusal
 * consumes no number and stores nothing.
 */
@Tag("integration")
class AdvancePaymentIT extends SettlementItBase {

    private static final String INVALID = "INVOICE_ADVANCE_PAYMENT_INVALID";

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE);
        today(today); // 10:00 Warsaw: a whole second
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    /** A confirmed order of the buyer: 10 × {@code unitNet} at 23 %, nothing issued; published to the inventory mock. */
    private Order order(String unitNet, String lineNet) {
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        o.line("A", "szt.", 10, 10, unitNet, lineNet, "23");
        return o.publish();
    }

    /** 10 × 100.00 at 23 %: gross 1230.00. */
    private Order order1230() {
        return order("100.0000", "1000.00");
    }

    /** An advance request body; {@code extra} adds or overrides fields. */
    private static Map<String, Object> zalBody(Order o, String amount, Map<String, Object> extra) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("salesOrderId", o.id.toString());
        in.put("kind", "ADVANCE");
        in.put("amountGross", amount);
        in.putAll(extra);
        return in;
    }

    private ResultActions issueAs(Map<String, Object> body, String key) throws Exception {
        MockHttpServletRequestBuilder b = as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        return mvc.perform(b);
    }

    private ResultActions zal(Order o, String amount, Map<String, Object> extra) throws Exception {
        return issueAs(zalBody(o, amount, extra), null);
    }

    private JsonNode zalIssued(Order o, String amount, Map<String, Object> extra) throws Exception {
        return body(zal(o, amount, extra).andExpect(status().isCreated()));
    }

    private void zalRefused(Order o, String amount, Map<String, Object> extra, int status, String code)
            throws Exception {
        zal(o, amount, extra).andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    /** {@code payment} field of a new payment. */
    private static Map<String, Object> newPayment(String method, LocalDate date, String registerId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("method", method);
        p.put("date", date.toString());
        if (registerId != null) {
            p.put("registerId", registerId);
        }
        return Map.of("payment", p);
    }

    private static Map<String, Object> newPayment(String method, LocalDate date, String registerId,
                                                  List<String> acknowledged) {
        Map<String, Object> p = new LinkedHashMap<>(newPaymentFields(method, date, registerId));
        p.put("acknowledgedWarnings", acknowledged);
        return Map.of("payment", p);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> newPaymentFields(String method, LocalDate date, String registerId) {
        return (Map<String, Object>) newPayment(method, date, registerId).get("payment");
    }

    private static Map<String, Object> existing(String paymentId) {
        return Map.of("paymentId", paymentId);
    }

    private JsonNode payment(String paymentId) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", paymentId), null, FINANCE).andExpect(status().isOk()));
    }

    private String balanceOf(String registerId) throws Exception {
        return body(send(get(BASE + "/cash-registers/{id}", registerId), null, FINANCE)).get("balance").asString();
    }

    /** The one payment row of this test company named {@code number} (or the only one when null). */
    private Map<String, Object> paymentRow(String number) {
        return jdbc.queryForMap("SELECT id, number, amount, allocated_amount, description, status, acknowledged_warnings,"
                + " counterparty_id, method FROM payment_entries WHERE company_id = ? AND number = ?", seller, number);
    }

    private List<Map<String, Object>> allocationsOn(String invoiceId) {
        return jdbc.queryForList("""
                SELECT a.payment_id, a.amount, a.status, a.origin, a.release_origin FROM payment_allocations a
                WHERE a.company_id = ? AND a.invoice_id = ?::uuid ORDER BY a.created_at, a.id""", seller, invoiceId);
    }

    /** Spec §5.2 M6 over the tables: Σ open(sales) − Σ unallocated(IN) + Σ unallocated(OUT) of the buyer. */
    private BigDecimal net() {
        return jdbc.queryForObject("""
                SELECT COALESCE((SELECT SUM(gross_amount - credited_amount - settled_amount) FROM invoices
                                 WHERE issuer_company_id = ? AND buyer_counterparty_id = ? AND kind IN ('DIRECT','ADVANCE')
                                   AND status <> 'CANCELLED'), 0)
                     - COALESCE((SELECT SUM(amount - allocated_amount) FROM payment_entries
                                 WHERE company_id = ? AND counterparty_id = ? AND status = 'POSTED'
                                   AND purpose = 'COUNTERPARTY' AND direction = 'IN'), 0)
                     + COALESCE((SELECT SUM(amount - allocated_amount) FROM payment_entries
                                 WHERE company_id = ? AND counterparty_id = ? AND status = 'POSTED'
                                   AND purpose = 'COUNTERPARTY' AND direction = 'OUT'), 0)""",
                BigDecimal.class, seller, buyer, seller, buyer, seller, buyer);
    }

    /** Nothing of a refused issue is stored: no invoice, no FZ number, no payment, no KP/KW/PB number. */
    private void nothingStored() {
        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(paymentRows()).isZero();
        assertThat(settlementSequences()).isZero();
    }

    private String register(String code, LocalDate openingDate, String openingBalance) throws Exception {
        return cashRegister(code, openingDate, openingBalance);
    }

    // ------------------------------------------------------------------------------------------ §14.1

    @Test
    void example14_1() throws Exception {
        String k1 = register("K1", today.minusDays(3), "500.00");
        Order o = order1230();

        // 1. KP 300.00 + ZAL 300.00 allocated in full
        JsonNode zal = zalIssued(o, "300.00", newPayment("CASH", today, k1));
        assertThat(zal.get("number").asString()).isEqualTo("FZ/" + period() + "/0001");
        assertThat(zal.get("saleDate").asString()).isEqualTo(today.toString());
        assertThat(zal.get("payable").asString()).isEqualTo("300.00");
        assertThat(zal.get("settled").asString()).isEqualTo("300.00");
        assertThat(zal.get("open").asString()).isEqualTo("0.00");
        assertThat(zal.get("paymentStatus").asString()).isEqualTo("PAID");
        String kpNumber = "KP/K1/" + today.getYear() + "/0001";
        Map<String, Object> kp = paymentRow(kpNumber);
        assertThat((BigDecimal) kp.get("amount")).isEqualByComparingTo("300.00");
        assertThat((BigDecimal) kp.get("allocated_amount")).isEqualByComparingTo("300.00");
        assertThat(kp.get("description")).isEqualTo("Zaliczka " + zal.get("number").asString());
        assertThat(kp.get("counterparty_id")).isEqualTo(buyer);
        assertThat(kp.get("acknowledged_warnings")).isNull();
        List<Map<String, Object>> onZal = allocationsOn(id(zal));
        assertThat(onZal).hasSize(1);
        assertThat(onZal.getFirst()).containsEntry("origin", "ADVANCE_INVOICE").containsEntry("status", "LIVE")
                .containsEntry("payment_id", kp.get("id"));
        assertThat(balanceOf(k1)).isEqualTo("800.00");

        // 2. WZ 10 → ROZ 1230.00 − 300.00
        o.wz(o.lines.getFirst().orderLineId(), 10, today).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("payable").asString()).isEqualTo("930.00");
        assertThat(roz.get("paymentStatus").asString()).isEqualTo("UNPAID");

        // 3. PB IN 1000.00, autoAllocate → ROZ paid, 70.00 left on the PB
        Map<String, Object> bank = transfer("IN", buyer, "1000.00", today);
        bank.put("autoAllocate", true);
        JsonNode pb = paid(bank);
        assertThat(paymentStatusOf(id(roz))).isEqualTo("PAID");
        assertThat(pb.get("allocated").asString()).isEqualTo("930.00");
        assertThat(pb.get("unallocated").asString()).isEqualTo("70.00");

        // 4. KW 70.00 targeting the PB
        clock.advance(Duration.ofSeconds(1));
        Map<String, Object> kw = cash("OUT", k1, "70.00", today);
        kw.put("purpose", "COUNTERPARTY");
        kw.put("counterpartyId", buyer.toString());
        kw.remove("description");
        kw.put("allocations", List.of(row("PAYMENT", id(pb), "70.00")));
        JsonNode refund = paid(kw);
        assertThat(refund.get("number").asString()).isEqualTo("KW/K1/" + today.getYear() + "/0001");
        assertThat(payment(id(pb)).get("allocated").asString()).isEqualTo("1000.00");
        assertThat(refund.get("allocated").asString()).isEqualTo("70.00");
        assertThat(balanceOf(k1)).isEqualTo("730.00");
        assertThat(net()).isEqualByComparingTo("0.00");
    }

    // ------------------------------------------------------------------------------------------ existing payment

    @Test
    void zalFromExistingPaymentTakesItsDate() throws Exception {
        Order o = order1230();
        JsonNode pb = paid(transfer("IN", buyer, "500.00", today.minusDays(2)));

        JsonNode zal = zalIssued(o, "300.00", existing(id(pb)));

        assertThat(zal.get("saleDate").asString()).isEqualTo(today.minusDays(2).toString());
        assertThat(zal.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT advance_paid_at FROM invoices WHERE id = ?::uuid", LocalDate.class,
                id(zal))).isEqualTo(today.minusDays(2));
        JsonNode p = payment(id(pb));
        assertThat(p.get("allocated").asString()).isEqualTo("300.00");
        assertThat(p.get("unallocated").asString()).isEqualTo("200.00");
        assertThat(allocationsOn(id(zal))).singleElement().satisfies(a ->
                assertThat(a).containsEntry("origin", "ADVANCE_INVOICE"));
        assertThat(paymentRows()).isEqualTo(1); // no new payment

        // the same date given explicitly is accepted too
        JsonNode second = zalIssued(o, "200.00", Map.of("paymentId", id(pb), "paidAt", today.minusDays(2).toString()));
        assertThat(second.get("paymentStatus").asString()).isEqualTo("PAID");
        assertThat(payment(id(pb)).get("unallocated").asString()).isEqualTo("0.00");
    }

    @Test
    void paidAtDifferentFromPaymentDateIs422() throws Exception {
        Order o = order1230();
        JsonNode pb = paid(transfer("IN", buyer, "500.00", today.minusDays(2)));
        int rows = paymentRows();
        int numbers = settlementSequences();

        zalRefused(o, "300.00", Map.of("paymentId", id(pb), "paidAt", today.toString()), 422, INVALID);
        Map<String, Object> fresh = new LinkedHashMap<>(newPayment("BANK_TRANSFER", today, null));
        fresh.put("paidAt", today.minusDays(1).toString());
        zalRefused(o, "300.00", fresh, 422, INVALID);

        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(paymentRows()).isEqualTo(rows);
        assertThat(settlementSequences()).isEqualTo(numbers);
        assertThat(payment(id(pb)).get("unallocated").asString()).isEqualTo("500.00");
    }

    @Test
    void bothFieldsIs422AndConsumesNoNumber() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order1230();
        Map<String, Object> both = new LinkedHashMap<>(newPayment("CASH", today, k1));
        both.put("paymentId", UUID.randomUUID().toString());

        zalRefused(o, "300.00", both, 422, INVALID);

        verify(inventory, never()).fetch(any(), any()); // refused before inventory is asked
        nothingStored();
        assertThat(balanceOf(k1)).isEqualTo("0.00");
    }

    @Test
    void paymentOfOtherCounterpartyOutCancelledOrTooSmallIs422() throws Exception {
        Order o = order1230();
        UUID other = counterparty("Inny Klient sp. z o.o.", "1234563218", true, false);
        JsonNode ofOther = paid(transfer("IN", other, "500.00", today));
        JsonNode out = paid(transfer("OUT", buyer, "500.00", today));
        JsonNode cancelled = paid(transfer("IN", buyer, "500.00", today));
        cancelPayment(id(cancelled), "pomyłka").andExpect(status().isOk());
        JsonNode small = paid(transfer("IN", buyer, "299.99", today));
        JsonNode notCounterparty = paid(cash("IN", register("K1", today, "0.00"), "500.00", today)); // purpose OTHER
        int numbers = settlementSequences();

        // of another counterparty, outgoing, cancelled, too small, not a counterparty payment, unknown (or another
        // company's: the same lookup by company)
        for (String paymentId : List.of(id(ofOther), id(out), id(cancelled), id(small), id(notCounterparty),
                UUID.randomUUID().toString())) {
            zalRefused(o, "300.00", existing(paymentId), 422, INVALID);
        }
        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(settlementSequences()).isEqualTo(numbers);
        assertThat(allocationRows()).isZero();
    }

    @Test
    void paymentFieldsOnNonAdvanceKindIs422() throws Exception {
        Order o = order1230();
        o.wz(o.lines.getFirst().orderLineId(), 10, today).publish();
        JsonNode pb = paid(transfer("IN", buyer, "1230.00", today));

        for (String kind : List.of("DIRECT", "PROFORMA")) {
            Map<String, Object> byId = new LinkedHashMap<>();
            byId.put("salesOrderId", o.id.toString());
            byId.put("kind", kind);
            byId.put("paymentId", id(pb));
            issueAs(byId, null).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value(INVALID));
            Map<String, Object> fresh = new LinkedHashMap<>(newPayment("BANK_TRANSFER", today, null));
            fresh.put("salesOrderId", o.id.toString());
            fresh.put("kind", kind);
            issueAs(fresh, null).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value(INVALID));
        }

        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FV")).isZero();
        assertThat(sequence("PRO")).isZero();
        assertThat(payment(id(pb)).get("unallocated").asString()).isEqualTo("1230.00");
    }

    // ------------------------------------------------------------------------------------------ WS-3 compatibility

    @Test
    void zalWithoutPaymentWorksAsInWs3() throws Exception {
        Order o = order1230();

        zalRefused(o, "300.00", Map.of(), 422, "INVOICE_ADVANCE_AMOUNT_INVALID"); // paidAt still required
        JsonNode zal = zalIssued(o, "300.00", Map.of("paidAt", today.minusDays(1).toString()));

        assertThat(zal.get("number").asString()).isEqualTo("FZ/" + period() + "/0001");
        assertThat(zal.get("saleDate").asString()).isEqualTo(today.minusDays(1).toString());
        assertThat(zal.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(zal.get("settled").asString()).isEqualTo("0.00");
        assertThat(paymentRows()).isZero();
        assertThat(allocationRows()).isZero();
    }

    // ------------------------------------------------------------------------------------------ warnings

    @Test
    void cashZalAboveLimitNeedsAcknowledgement() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order("2000.0000", "20000.00"); // gross 24600.00 > 15000.00: the transaction counts (art. 19)

        JsonNode refused = body(zal(o, "1000.00", newPayment("CASH", today, k1))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED")));
        assertThat(refused.get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");

        JsonNode zal = zalIssued(o, "1000.00", newPayment("CASH", today, k1, List.of("CASH_LIMIT")));

        assertThat(zal.get("paymentStatus").asString()).isEqualTo("PAID");
        Map<String, Object> kp = paymentRow("KP/K1/" + today.getYear() + "/0001");
        assertThat(kp.get("acknowledged_warnings")).isEqualTo("CASH_LIMIT");
        assertThat(balanceOf(k1)).isEqualTo("1000.00");
        assertThat(auditActions()).contains("WARNINGS_ACKNOWLEDGED", "PAYMENT_POSTED", "ALLOCATION_CREATED");
    }

    @Test
    void mppZalNotPaidByTransferWarns() throws Exception {
        Order o = order1230();
        Map<String, Object> card = new LinkedHashMap<>(newPayment("CARD", today, null));
        card.put("splitPayment", true);
        card.put("paidAt", today.toString());

        JsonNode refused = body(zal(o, "300.00", card).andExpect(status().isUnprocessableContent()));
        assertThat(refused.get("code").asString()).isEqualTo("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED");
        assertThat(refused.get("warnings").toString()).isEqualTo("[\"SPLIT_PAYMENT\"]");

        Map<String, Object> fields = new LinkedHashMap<>(newPaymentFields("BANK_TRANSFER", today, null));
        fields.put("bankReference", "MPP-ZAL-1");
        Map<String, Object> transfer = new LinkedHashMap<>();
        transfer.put("payment", fields);
        transfer.put("splitPayment", true);
        JsonNode zal = zalIssued(o, "300.00", transfer);
        assertThat(zal.get("splitPayment").asBoolean()).isTrue();
        Map<String, Object> pb = paymentRow("PB/" + today.getYear() + "/00001");
        assertThat(pb.get("method")).isEqualTo("BANK_TRANSFER");
        assertThat(pb.get("acknowledged_warnings")).isNull();
    }

    @Test
    void failedAttachRollsBackInvoiceNumberAndPayment() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order("2000.0000", "20000.00");

        zalRefused(o, "1000.00", newPayment("CASH", today, k1), 422, "PAYMENT_WARNINGS_NOT_ACKNOWLEDGED");

        nothingStored();
        assertThat(balanceOf(k1)).isEqualTo("0.00");
        assertThat(allocationRows()).isZero();
        // the next attempt takes the first numbers
        JsonNode zal = zalIssued(o, "1000.00", newPayment("CASH", today, k1, List.of("CASH_LIMIT")));
        assertThat(zal.get("number").asString()).isEqualTo("FZ/" + period() + "/0001");
        assertThat(paymentRow("KP/K1/" + today.getYear() + "/0001")).isNotEmpty();
    }

    // ------------------------------------------------------------------------------------------ cash rules

    @Test
    void cashDateInClosedPeriodIs409() throws Exception {
        String k1 = register("K1", today.minusDays(5), "100.00");
        paid(cash("IN", k1, "10.00", today.minusDays(4)));
        body(send(post(BASE + "/cash-registers/{id}/reports", k1), Map.of("periodTo", today.minusDays(2).toString()),
                FINANCE).andExpect(status().isCreated()));
        Order o = order1230();
        int numbers = settlementSequences();

        zalRefused(o, "300.00", newPayment("CASH", today.minusDays(3), k1), 409, "CASH_DATE_IN_CLOSED_PERIOD");
        zalRefused(o, "300.00", newPayment("CASH", today.minusDays(6), k1), 422, "CASH_DATE_INVALID");
        zalRefused(o, "300.00", newPayment("CASH", today.plusDays(1), k1), 422, INVALID);
        zalRefused(o, "300.00", newPayment("CASH", today, null), 422, INVALID);
        zalRefused(o, "300.00", newPayment("CASH", today, UUID.randomUUID().toString()), 422, INVALID);
        zalRefused(o, "300.00", newPayment("BANK_TRANSFER", today, k1), 422, INVALID);
        zalRefused(o, "300.00", newPayment("CHEQUE", today, null), 422, INVALID);
        zalRefused(o, "300.00", newPayment("CARD", LocalDate.of(1999, 12, 31), null), 422, INVALID);
        Map<String, Object> cardWithReference = new LinkedHashMap<>(newPaymentFields("CARD", today, null));
        cardWithReference.put("bankReference", "X-1");
        zalRefused(o, "300.00", Map.of("payment", cardWithReference), 422, INVALID);
        zalRefused(o, "300.00", newPayment("CASH", today, k1, java.util.Arrays.asList("CASH_LIMIT", null)), 422,
                INVALID);

        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(settlementSequences()).isEqualTo(numbers);
        // the open period itself is fine
        JsonNode zal = zalIssued(o, "300.00", newPayment("CASH", today.minusDays(1), k1));
        assertThat(zal.get("saleDate").asString()).isEqualTo(today.minusDays(1).toString());
        assertThat(balanceOf(k1)).isEqualTo("410.00");
    }

    @Test
    void archivedRegisterAndDuplicateBankReferenceAreRefused() throws Exception {
        String k2 = register("K2", today.minusDays(3), "0.00");
        send(post(BASE + "/cash-registers/{id}/archive", k2), null, FINANCE).andExpect(status().isOk());
        Order o = order1230();
        Map<String, Object> bank = transfer("IN", buyer, "50.00", today);
        bank.put("bankReference", "REF-7");
        paid(bank);

        zalRefused(o, "300.00", newPayment("CASH", today, k2), 409, "CASH_REGISTER_ARCHIVED");
        Map<String, Object> dup = new LinkedHashMap<>(newPaymentFields("BANK_TRANSFER", today, null));
        dup.put("bankReference", " REF-7 ");
        zalRefused(o, "300.00", Map.of("payment", dup), 409, "PAYMENT_DUPLICATE_REFERENCE");

        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
    }

    // ------------------------------------------------------------------------------------------ afterwards

    @Test
    void korZalToZeroReleasesThePaymentForRefund() throws Exception {
        String k1 = register("K1", today.minusDays(3), "500.00");
        Order o = order1230();
        JsonNode zal = zalIssued(o, "300.00", newPayment("CASH", today, k1));
        String kpId = paymentRow("KP/K1/" + today.getYear() + "/0001").get("id").toString();
        clock.advance(Duration.ofSeconds(1));

        JsonNode kor = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(zal)), seller,
                        "COMPANY_FINANCE").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Rezygnacja z zamówienia\",\"zeroAll\":true}")).andExpect(status().isCreated()));
        assertThat(kor.get("faKind").asString()).isEqualTo("KOR_ZAL");

        List<Map<String, Object>> onZal = allocationsOn(id(zal));
        assertThat(onZal).singleElement().satisfies(a -> assertThat(a).containsEntry("status", "RELEASED")
                .containsEntry("release_origin", "CORRECTION"));
        assertThat(payment(kpId).get("unallocated").asString()).isEqualTo("300.00");
        assertThat(net()).isEqualByComparingTo("-300.00"); // the buyer's money is owed back

        clock.advance(Duration.ofSeconds(1));
        Map<String, Object> kw = cash("OUT", k1, "300.00", today);
        kw.put("purpose", "COUNTERPARTY");
        kw.put("counterpartyId", buyer.toString());
        kw.remove("description");
        kw.put("allocations", List.of(row("PAYMENT", kpId, "300.00")));
        paid(kw);

        assertThat(payment(kpId).get("unallocated").asString()).isEqualTo("0.00");
        assertThat(net()).isEqualByComparingTo("0.00");
        assertThat(balanceOf(k1)).isEqualTo("500.00");
    }

    @Test
    void cancelZalLeavesPaymentUnallocated() throws Exception {
        Order o = order1230();
        Map<String, Object> fields = new LinkedHashMap<>(newPaymentFields("BANK_TRANSFER", today, null));
        fields.put("bankReference", "ZAL-REF-1");
        JsonNode zal = zalIssued(o, "300.00", Map.of("payment", fields));
        Map<String, Object> pb = paymentRow("PB/" + today.getYear() + "/00001");
        clock.advance(Duration.ofSeconds(1));

        cancel(id(zal)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        JsonNode p = payment(pb.get("id").toString());
        assertThat(p.get("status").asString()).isEqualTo("POSTED");
        assertThat(p.get("unallocated").asString()).isEqualTo("300.00");
        assertThat(p.get("bankReference").asString()).isEqualTo("ZAL-REF-1");
        assertThat(allocationsOn(id(zal))).singleElement().satisfies(a -> assertThat(a)
                .containsEntry("status", "RELEASED").containsEntry("release_origin", "INVOICE_CANCELLED"));
        assertThat(net()).isEqualByComparingTo("-300.00");
    }

    @Test
    void sameIdempotencyKeyIssuesOneZalAndOnePayment() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order1230();
        String key = "zal-" + UUID.randomUUID();
        Map<String, Object> body = zalBody(o, "300.00", newPayment("CASH", today, k1));

        String number = body(issueAs(body, key).andExpect(status().isCreated())).get("number").asString();
        JsonNode replay = body(issueAs(body, key).andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true")));

        assertThat(replay.get("number").asString()).isEqualTo(number);
        assertThat(invoiceRows()).isEqualTo(1);
        assertThat(paymentRows()).isEqualTo(1);
        assertThat(balanceOf(k1)).isEqualTo("300.00");
    }

    // ------------------------------------------------------------------------------------------ fix round 1

    /** {@code Fa/Platnosc/FormaPlatnosci} of the ZAL's stored FA(3) document (1 cash, 2 card, 6 transfer). */
    private String formaPlatnosci(String invoiceId) throws Exception {
        byte[] xml = jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid"
                + " AND doc_kind = 'XML'", byte[].class, invoiceId);
        return Fa3Xml.text(Fa3Xml.parse(xml), "//f:Fa/f:Platnosc/f:FormaPlatnosci");
    }

    @Test
    void zalPaymentFormFollowsThePayment() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order1230();

        JsonNode cashZal = zalIssued(o, "300.00", newPayment("CASH", today, k1)); // company default: PRZELEW
        assertThat(cashZal.get("paymentMethod").asString()).isEqualTo("GOTOWKA");
        assertThat(formaPlatnosci(id(cashZal))).isEqualTo("1");
        Document doc = Fa3Xml.parse(jdbc.queryForObject("SELECT content FROM invoice_documents WHERE invoice_id = ?::uuid"
                + " AND doc_kind = 'XML'", byte[].class, id(cashZal)));
        assertThat(Fa3Xml.count(doc, "//f:Fa/f:Platnosc/f:RachunekBankowy")).isZero();
        assertThat(Fa3Xml.text(doc, "//f:Fa/f:Platnosc/f:Zaplacono")).isEqualTo("1");

        JsonNode pb = paid(transfer("IN", buyer, "200.00", today));
        JsonNode bankZal = zalIssued(o, "200.00", Map.of("paymentId", id(pb), "paymentMethod", "przelew"));
        assertThat(bankZal.get("paymentMethod").asString()).isEqualTo("PRZELEW");
        assertThat(formaPlatnosci(id(bankZal))).isEqualTo("6");

        JsonNode cardZal = zalIssued(o, "100.00", newPayment("CARD", today, null));
        assertThat(cardZal.get("paymentMethod").asString()).isEqualTo("KARTA");
        assertThat(formaPlatnosci(id(cardZal))).isEqualTo("2");

        // OTHER names no form: the explicit (or default) one stays
        Map<String, Object> other = new LinkedHashMap<>(newPayment("OTHER", today, null));
        other.put("paymentMethod", "KARTA");
        assertThat(zalIssued(o, "50.00", other).get("paymentMethod").asString()).isEqualTo("KARTA");
    }

    @Test
    void paymentMethodContradictingThePaymentIs422() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order1230();
        JsonNode pb = paid(transfer("IN", buyer, "300.00", today));
        int numbers = settlementSequences();
        int rows = paymentRows();

        Map<String, Object> cash = new LinkedHashMap<>(newPayment("CASH", today, k1));
        cash.put("paymentMethod", "PRZELEW");
        zalRefused(o, "300.00", cash, 422, INVALID);
        zalRefused(o, "300.00", Map.of("paymentId", id(pb), "paymentMethod", "GOTOWKA"), 422, INVALID);

        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(settlementSequences()).isEqualTo(numbers);
        assertThat(paymentRows()).isEqualTo(rows);
        assertThat(balanceOf(k1)).isEqualTo("0.00");
        assertThat(payment(id(pb)).get("unallocated").asString()).isEqualTo("300.00");
    }

    @Test
    void snapshotWithoutCounterpartyIdIs503() throws Exception {
        String k1 = register("K1", today.minusDays(3), "0.00");
        Order o = order1230();
        o.counterparty = new InvoiceSource.Counterparty(null, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        o.publish();

        zalRefused(o, "300.00", newPayment("CASH", today, k1), 503, "DEPENDENCY_UNAVAILABLE");

        nothingStored();
        assertThat(balanceOf(k1)).isEqualTo("0.00");
    }
}
