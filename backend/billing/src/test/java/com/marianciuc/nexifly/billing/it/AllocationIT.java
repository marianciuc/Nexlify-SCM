package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.settlement.AllocationOrigin;
import com.marianciuc.nexifly.billing.settlement.AllocationService;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** Allocation of payments to direct invoices and counter-payments (spec §5.7, examples §14.1) through the API. */
@Tag("integration")
class AllocationIT extends SettlementItBase {

    @Autowired AllocationService allocations;
    @Autowired SettlementLock settlementLock;
    @Autowired InvoiceRepository invoiceRows;

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE);
        today(today); // 10:00 Warsaw: a whole second, so stored timestamps compare exactly
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static String id(JsonNode n) {
        return n.get("id").asString();
    }

    private Map<String, Object> bank(String direction, UUID party, String amount) {
        return transfer(direction, party, amount, today);
    }

    private Map<String, Object> bankTo(UUID party, String amount, List<Map<String, Object>> rows) {
        Map<String, Object> in = bank("IN", party, amount);
        in.put("allocations", rows);
        return in;
    }

    private JsonNode invoiceAllocations(String invoiceId, String roles) throws Exception {
        return body(send(get(BASE + "/invoices/{id}/allocations", invoiceId), null, roles));
    }

    private JsonNode payment(String paymentId) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", paymentId), null, FINANCE).andExpect(status().isOk()));
    }

    private JsonNode proposal(UUID party, String query) throws Exception {
        return body(send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal" + query, party), null,
                FINANCE));
    }

    private String releaseOriginOf(String allocationId) {
        return jdbc.queryForObject("SELECT release_origin FROM payment_allocations WHERE id = ?::uuid", String.class,
                allocationId);
    }

    /** Example §14.1 steps 1–3: ZAL FZ 300.00 without a payment, ROZ FV 930.00, PB 1000.00 auto-allocated. */
    private record Example(String zal, String roz, JsonNode pb) {
    }

    private Example example14_1() throws Exception {
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        UUID line = o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        JsonNode zal = body(mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"300.00\",\"paidAt\":\"%s\"}"
                        .formatted(o.id, today))).andExpect(status().isCreated()));
        o.wz(line, 10, today).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("gross").asString()).isEqualTo("930.00");
        Map<String, Object> in = bank("IN", buyer, "1000.00");
        in.put("autoAllocate", true);
        return new Example(id(zal), id(roz), paid(in));
    }

    // ------------------------------------------------------------------------------------------ allocate

    @Test
    void partialThenFullPaymentChangesStatus() throws Exception {
        JsonNode fv = fv615(buyer);
        assertThat(fv.get("gross").asString()).isEqualTo("615.00");
        assertThat(paymentStatusOf(id(fv))).isEqualTo("UNPAID");

        JsonNode p1 = paid(bankTo(buyer, "400.00", List.of(row("SALES_INVOICE", id(fv), "400.00"))));
        assertThat(p1.get("allocated").asString()).isEqualTo("400.00");
        assertThat(p1.get("unallocated").asString()).isEqualTo("0.00");
        assertThat(p1.get("actions").get("canAllocate").asBoolean()).isFalse();
        JsonNode a = p1.get("allocations").get(0);
        assertThat(a.get("targetType").asString()).isEqualTo("SALES_INVOICE");
        assertThat(a.get("targetId").asString()).isEqualTo(id(fv));
        assertThat(a.get("targetNumber").asString()).isEqualTo(fv.get("number").asString());
        assertThat(a.get("paymentNumber").asString()).isEqualTo(p1.get("number").asString());
        assertThat(a.get("paymentMethod").asString()).isEqualTo("BANK_TRANSFER");
        assertThat(a.get("origin").asString()).isEqualTo("USER");
        assertThat(a.get("status").asString()).isEqualTo("LIVE");
        assertThat(a.get("createdAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(a.get("actions").get("canRelease").asBoolean()).isTrue();
        assertThat(settledOf(id(fv))).isEqualByComparingTo("400.00");
        assertThat(paymentStatusOf(id(fv))).isEqualTo("PARTIALLY_PAID");

        JsonNode p2 = paid(bank("IN", buyer, "215.00"));
        assertThat(p2.get("actions").get("canAllocate").asBoolean()).isTrue();
        JsonNode after = body(allocate(id(p2), List.of(row("SALES_INVOICE", id(fv), "215.00")), null)
                .andExpect(status().isOk()));
        assertThat(after.get("allocated").asString()).isEqualTo("215.00");
        assertThat(after.get("allocations").size()).isEqualTo(1);
        assertThat(settledOf(id(fv))).isEqualByComparingTo("615.00");
        assertThat(paymentStatusOf(id(fv))).isEqualTo("PAID");
        assertThat(auditActions()).contains("ALLOCATION_CREATED");
        // a paid invoice accepts nothing more in the IN direction
        JsonNode p3 = paid(bank("IN", buyer, "1.00"));
        allocate(id(p3), List.of(row("SALES_INVOICE", id(fv), "1.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
    }

    @Test
    void rowsAreSequentialAllOrNothing() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bank("IN", buyer, "700.00"));

        // 400 fits, the second row then finds only 215.00 open on the invoice
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv), "400.00"), row("SALES_INVOICE", id(fv), "300.00")), null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_OPEN"));
        // 400 fits, the second row then finds only 300.00 unallocated on the payment
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv), "400.00"), row("SALES_INVOICE", id(fv), "400.00")), null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_PAYMENT"));
        assertThat(allocationRows()).isZero();
        assertThat(payment(id(p)).get("allocated").asString()).isEqualTo("0.00");
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        assertThat(auditActions()).doesNotContain("ALLOCATION_CREATED");

        // two rows on one invoice that fit together are applied in order
        JsonNode ok = body(allocate(id(p), List.of(row("SALES_INVOICE", id(fv), "400.00"),
                row("SALES_INVOICE", id(fv), "215.00")), null).andExpect(status().isOk()));
        assertThat(ok.get("allocated").asString()).isEqualTo("615.00");
        assertThat(ok.get("unallocated").asString()).isEqualTo("85.00");
        assertThat(allocationRows()).isEqualTo(2);

        // registration with an exceeding row stores neither the payment nor its number
        int before = paymentRows();
        int numbers = settlementSequences();
        JsonNode fv2 = fv615(buyer);
        pay(bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(fv2), "100.01"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_PAYMENT"));
        assertThat(paymentRows()).isEqualTo(before);
        assertThat(settlementSequences()).isEqualTo(numbers);
        // amounts of rows are validated as text before anything else
        pay(bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(fv2), "1e2"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv2), "0.001")), null).andExpect(status().isBadRequest());
        allocate(id(p), List.of(row("INVOICE", id(fv2), "1.00")), null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            many.add(row("SALES_INVOICE", id(fv2), "1.00"));
        }
        allocate(id(p), many, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"));
        send(post(BASE + "/payment-journal/{id}/allocations", id(p)), "{}", FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"));
        for (String bad : List.of("{\"allocations\":[null]}",
                "{\"allocations\":[{\"targetType\":\"SALES_INVOICE\",\"amount\":\"1.00\"}]}")) {
            send(post(BASE + "/payment-journal/{id}/allocations", id(p)), bad, FINANCE)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        }
        send(post(BASE + "/payment-journal/{id}/allocations", id(p)), "{\"autoAllocate\":true,"
                + "\"acknowledgedWarnings\":[\"WHATEVER\"]}", FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("acknowledgedWarnings"));
        assertThat(allocationRows()).isEqualTo(2);
    }

    @Test
    void otherCounterpartyOrCompanyTargetIs422() throws Exception {
        UUID otherBuyer = counterparty("Inny klient", null, true, false);
        JsonNode foreignBuyerFv = fv615(otherBuyer);
        UUID mine = seller;
        UUID otherCompany = UUID.randomUUID();
        companies.save(new CompanyProfile(otherCompany, "Obca sp. z o.o.", "5260250995", "ul. Obca 1, 00-001 Warszawa",
                "PL61109010140000071219812874"));
        seller = otherCompany;
        JsonNode foreignCompanyFv = fv615(buyer); // same counterparty id, another company
        seller = mine;

        JsonNode p = paid(bank("IN", buyer, "100.00"));
        for (String target : List.of(id(foreignBuyerFv), id(foreignCompanyFv), UUID.randomUUID().toString())) {
            allocate(id(p), List.of(row("SALES_INVOICE", target, "10.00")), null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        }
        int before = paymentRows();
        pay(bankTo(buyer, "10.00", List.of(row("SALES_INVOICE", id(foreignCompanyFv), "10.00"))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        assertThat(paymentRows()).isEqualTo(before);
        // a payment without a counterparty cannot be allocated
        String k1 = cashRegister("K1", today.minusDays(3), "0.00");
        Map<String, Object> other = cash("IN", k1, "10.00", today);
        other.put("autoAllocate", true);
        pay(other).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        JsonNode otherKp = paid(cash("IN", k1, "10.00", today));
        allocate(id(otherKp), List.of(row("SALES_INVOICE", id(foreignBuyerFv), "1.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        assertThat(allocationRows()).isZero();
        assertThat(settledOf(id(foreignCompanyFv))).isEqualByComparingTo("0.00");
    }

    @Test
    void cancelledProformaAndCorrectionTargetsAre422() throws Exception {
        // pro forma
        Order pro = new Order();
        pro.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia", null, null, null, null, "PL");
        pro.line("A", "szt.", 1, 1, "100.0000", "100.00", "23");
        pro.publish();
        JsonNode proforma = body(issue(pro.id, "PROFORMA").andExpect(status().isCreated()));
        // correction of an invoice
        JsonNode fv = fv615(buyer);
        JsonNode correction = body(mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(fv)), seller,
                        "COMPANY_FINANCE").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Zwrot\",\"lines\":[{\"invoiceLineId\":\"%s\",\"quantity\":\"4\"}]}"
                        .formatted(fv.get("lines").get(0).get("id").asString())))
                .andExpect(status().isCreated()));
        // cancelled invoice
        JsonNode cancelled = fv615(buyer);
        cancel(id(cancelled)).andExpect(status().isOk());

        JsonNode p = paid(bank("IN", buyer, "100.00"));
        for (JsonNode target : List.of(proforma, correction, cancelled)) {
            allocate(id(p), List.of(row("SALES_INVOICE", id(target), "1.00")), null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        }
        // supplier invoices arrive later (Task 9)
        allocate(id(p), List.of(row("PURCHASE_INVOICE", UUID.randomUUID().toString(), "1.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        // the corrected original still takes money up to its new payable (615.00 − 123.00)
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv), "100.00")), null).andExpect(status().isOk());
        assertThat(allocationRows()).isEqualTo(1);
    }

    @Test
    void targetPaymentMustBeOppositeNotItself() throws Exception {
        UUID stranger = counterparty("Obcy", null, true, false);
        JsonNode in1 = paid(bank("IN", buyer, "100.00"));
        JsonNode in2 = paid(bank("IN", buyer, "50.00"));
        JsonNode strangerOut = paid(bank("OUT", stranger, "30.00"));
        JsonNode cancelledOut = paid(bank("OUT", buyer, "30.00"));
        cancelPayment(id(cancelledOut), "pomyłka").andExpect(status().isOk());
        JsonNode out = paid(bank("OUT", buyer, "30.00"));

        for (String[] c : new String[][] {{id(in1), id(in2)}, {id(in1), id(in1)}, {id(strangerOut), id(in1)},
                {id(in1), id(cancelledOut)}}) {
            allocate(c[0], List.of(row("PAYMENT", c[1], "10.00")), null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        }
        // a cancelled payment cannot be the source either
        allocate(id(cancelledOut), List.of(row("PAYMENT", id(in1), "10.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        // more than the target payment has free
        allocate(id(out), List.of(row("PAYMENT", id(in2), "30.00")), null).andExpect(status().isOk());
        JsonNode out2 = paid(bank("OUT", buyer, "30.00"));
        allocate(id(out2), List.of(row("PAYMENT", id(in2), "20.01")), null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_OPEN"));
        JsonNode target = payment(id(in2));
        assertThat(target.get("allocated").asString()).isEqualTo("30.00");
        assertThat(target.get("unallocated").asString()).isEqualTo("20.00");
        assertThat(target.get("allocations").get(0).get("paymentNumber").asString())
                .isEqualTo(out.get("number").asString());
        assertThat(target.get("allocations").get(0).get("targetNumber").asString())
                .isEqualTo(in2.get("number").asString());
        assertThat(payment(id(out)).get("unallocated").asString()).isEqualTo("0.00");
    }

    @Test
    void autoAllocateWithRowsIs422() throws Exception {
        JsonNode fv = fv615(buyer);
        Map<String, Object> both = bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(fv), "100.00")));
        both.put("autoAllocate", true);
        pay(both).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        assertThat(paymentRows()).isZero();
        JsonNode p = paid(bank("IN", buyer, "100.00"));
        send(post(BASE + "/payment-journal/{id}/allocations", id(p)), Map.of("autoAllocate", true,
                "allocations", List.of(row("SALES_INVOICE", id(fv), "100.00"))), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ALLOCATION_TARGET_INVALID"));
        // autoAllocate alone on an existing payment uses the FIFO plan
        JsonNode auto = body(send(post(BASE + "/payment-journal/{id}/allocations", id(p)),
                Map.of("autoAllocate", true), FINANCE).andExpect(status().isOk()));
        assertThat(auto.get("allocations").get(0).get("origin").asString()).isEqualTo("AUTO");
        assertThat(settledOf(id(fv))).isEqualByComparingTo("100.00");
    }

    /** Spec §5.13: a retried allocate with the same Idempotency-Key replays the answer and allocates once. */
    @Test
    void sameIdempotencyKeyAllocatesOnce() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bank("IN", buyer, "1000.00"));
        String key = "alloc-" + UUID.randomUUID();
        Map<String, Object> in = Map.of("autoAllocate", true);

        JsonNode first = body(send(post(BASE + "/payment-journal/{id}/allocations", id(p))
                .header("Idempotency-Key", key), in, FINANCE).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotency-Replayed")));
        JsonNode again = body(send(post(BASE + "/payment-journal/{id}/allocations", id(p))
                .header("Idempotency-Key", key), in, FINANCE).andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true")));

        assertThat(again.toString()).isEqualTo(first.toString());
        assertThat(allocationRows()).isEqualTo(1);
        assertThat(settledOf(id(fv))).isEqualByComparingTo("615.00");
        assertThat(payment(id(p)).get("unallocated").asString()).isEqualTo("385.00");
    }

    /** Spec §5.13: a retried release with the same Idempotency-Key replays the answer instead of a 409. */
    @Test
    void sameIdempotencyKeyReleasesOnce() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(fv), "615.00"))));
        String allocation = id(p.get("allocations").get(0));
        String key = "release-" + UUID.randomUUID();

        JsonNode first = body(send(post(BASE + "/payment-allocations/{id}/release", allocation)
                .header("Idempotency-Key", key), Map.of("reason", "Pomyłka"), FINANCE).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Idempotency-Replayed")));
        JsonNode again = body(send(post(BASE + "/payment-allocations/{id}/release", allocation)
                .header("Idempotency-Key", key), Map.of("reason", "Pomyłka"), FINANCE).andExpect(status().isOk())
                .andExpect(header().string("Idempotency-Replayed", "true")));

        assertThat(again.toString()).isEqualTo(first.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ?"
                + " AND action = 'ALLOCATION_RELEASED'", Integer.class, seller)).isEqualTo(1);
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        // without the key a second release is refused, never applied twice
        release(allocation, "Pomyłka").andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------------------------------ §14.1

    @Test
    void overpaymentStaysUnallocated() throws Exception {
        Example ex = example14_1();

        assertThat(paymentStatusOf(ex.roz())).isEqualTo("PAID");
        assertThat(settledOf(ex.roz())).isEqualByComparingTo("930.00");
        assertThat(ex.pb().get("allocated").asString()).isEqualTo("930.00");
        assertThat(ex.pb().get("unallocated").asString()).isEqualTo("70.00");
        assertThat(ex.pb().get("allocations").size()).isEqualTo(1);
        assertThat(ex.pb().get("allocations").get(0).get("origin").asString()).isEqualTo("AUTO");
        // the advance invoice is never picked automatically
        assertThat(settledOf(ex.zal())).isEqualByComparingTo("0.00");
        assertThat(ex.pb().get("actions").get("canAllocate").asBoolean()).isTrue();
    }

    @Test
    void refundOutTargetsTheOverpayingPayment() throws Exception {
        Example ex = example14_1();
        String k1 = cashRegister("K1", today.minusDays(3), "500.00");
        Map<String, Object> kw = cash("OUT", k1, "70.00", today);
        kw.put("purpose", "COUNTERPARTY");
        kw.put("counterpartyId", buyer.toString());
        kw.remove("description");
        kw.put("allocations", List.of(row("PAYMENT", id(ex.pb()), "70.00")));

        JsonNode refund = paid(kw);

        assertThat(refund.get("number").asString()).startsWith("KW/K1/");
        assertThat(refund.get("allocated").asString()).isEqualTo("70.00");
        assertThat(refund.get("description").isNull()).isTrue();
        JsonNode pb = payment(id(ex.pb()));
        assertThat(pb.get("allocated").asString()).isEqualTo("1000.00");
        assertThat(pb.get("unallocated").asString()).isEqualTo("0.00");
        assertThat(pb.get("allocations").size()).isEqualTo(2);
        assertThat(body(send(get(BASE + "/cash-registers/{id}", k1), null, FINANCE)).get("balance").asString())
                .isEqualTo("430.00");
    }

    // ------------------------------------------------------------------------------------------ release

    @Test
    void releaseReturnsMoneyAndSecondReleaseIs409() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(fv), "615.00"))));
        String allocation = id(p.get("allocations").get(0));

        release(allocation, null).andExpect(status().isBadRequest());
        release(allocation, " ").andExpect(status().isBadRequest());
        release(allocation, "x".repeat(256)).andExpect(status().isBadRequest());
        clock.advance(Duration.ofSeconds(5));
        JsonNode view = body(release(allocation, "Błędna faktura").andExpect(status().isOk()));

        assertThat(view.get("id").asString()).isEqualTo(id(p));
        assertThat(view.get("allocated").asString()).isEqualTo("0.00");
        assertThat(view.get("unallocated").asString()).isEqualTo("615.00");
        JsonNode released = view.get("allocations").get(0);
        assertThat(released.get("status").asString()).isEqualTo("RELEASED");
        assertThat(released.get("releaseReason").asString()).isEqualTo("Błędna faktura");
        assertThat(released.get("releasedAt").asString()).isEqualTo(clock.instant().toString());
        assertThat(released.get("releasedByEmail").asString()).isNotBlank();
        assertThat(released.get("actions").get("canRelease").asBoolean()).isFalse();
        assertThat(releaseOriginOf(allocation)).isEqualTo("USER");
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        assertThat(paymentStatusOf(id(fv))).isEqualTo("UNPAID");
        assertThat(auditActions()).contains("ALLOCATION_RELEASED");

        release(allocation, "jeszcze raz").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_ALREADY_RELEASED"));
        release(UUID.randomUUID().toString(), "brak").andExpect(status().isNotFound());
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
    }

    @Test
    void reallocateAfterRelease() throws Exception {
        JsonNode fv1 = fv615(buyer);
        JsonNode fv2 = fv615(buyer);
        JsonNode p = paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(fv1), "615.00"))));
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv2), "1.00")), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_EXCEEDS_PAYMENT"));

        release(id(p.get("allocations").get(0)), "Nie ta faktura").andExpect(status().isOk());
        JsonNode moved = body(allocate(id(p), List.of(row("SALES_INVOICE", id(fv2), "615.00")), null)
                .andExpect(status().isOk()));

        assertThat(moved.get("allocated").asString()).isEqualTo("615.00");
        assertThat(paymentStatusOf(id(fv1))).isEqualTo("UNPAID");
        assertThat(paymentStatusOf(id(fv2))).isEqualTo("PAID");
        assertThat(moved.get("allocations").size()).isEqualTo(2);
    }

    @Test
    void cancelPaymentReleasesSourceAndTargetAllocations() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode pb = paid(bankTo(buyer, "700.00", List.of(row("SALES_INVOICE", id(fv), "615.00"))));
        Map<String, Object> refundBody = bank("OUT", buyer, "85.00");
        refundBody.put("allocations", List.of(row("PAYMENT", id(pb), "85.00")));
        JsonNode refund = paid(refundBody);
        assertThat(payment(id(pb)).get("allocated").asString()).isEqualTo("700.00");

        JsonNode cancelled = body(cancelPayment(id(pb), "Zwrot przelewu").andExpect(status().isOk()));

        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("allocated").asString()).isEqualTo("0.00");
        assertThat(cancelled.get("allocations")).allSatisfy(a -> {
            assertThat(a.get("status").asString()).isEqualTo("RELEASED");
            assertThat(a.get("releaseReason").asString()).isEqualTo("Zwrot przelewu");
            assertThat(releaseOriginOf(a.get("id").asString())).isEqualTo("PAYMENT_CANCELLED");
        });
        assertThat(cancelled.get("allocations").size()).isEqualTo(2);
        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        JsonNode kw = payment(id(refund));
        assertThat(kw.get("allocated").asString()).isEqualTo("0.00");
        assertThat(kw.get("unallocated").asString()).isEqualTo("85.00");
        // and the other way round: cancelling the refund alone gives the overpayment back to its payment
        JsonNode pb2 = paid(bank("IN", buyer, "50.00"));
        Map<String, Object> r2 = bank("OUT", buyer, "50.00");
        r2.put("allocations", List.of(row("PAYMENT", id(pb2), "50.00")));
        JsonNode refund2 = paid(r2);
        cancelPayment(id(refund2), "pomyłka").andExpect(status().isOk());
        assertThat(payment(id(pb2)).get("unallocated").asString()).isEqualTo("50.00");
    }

    /** Sequence: pay → allocate → cancel the payment → pay again and allocate; cash and bank. */
    @Test
    void payAllocateCancelReallocate() throws Exception {
        JsonNode fv = fv615(buyer);
        String k1 = cashRegister("K1", today.minusDays(3), "0.00");
        Map<String, Object> kp = cash("IN", k1, "615.00", today);
        kp.put("purpose", "COUNTERPARTY");
        kp.put("counterpartyId", buyer.toString());
        kp.put("allocations", List.of(row("SALES_INVOICE", id(fv), "615.00")));
        JsonNode first = paid(kp);
        assertThat(paymentStatusOf(id(fv))).isEqualTo("PAID");

        cancelPayment(id(first), "Zła kwota").andExpect(status().isOk());
        assertThat(paymentStatusOf(id(fv))).isEqualTo("UNPAID");
        assertThat(body(send(get(BASE + "/cash-registers/{id}", k1), null, FINANCE)).get("balance").asString())
                .isEqualTo("0.00");

        JsonNode second = paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(fv), "615.00"))));
        assertThat(second.get("allocated").asString()).isEqualTo("615.00");
        assertThat(paymentStatusOf(id(fv))).isEqualTo("PAID");
        JsonNode history = invoiceAllocations(id(fv), FINANCE);
        assertThat(history.size()).isEqualTo(2);
        assertThat(history).extracting(a -> a.get("status").asString()).containsExactlyInAnyOrder("LIVE", "RELEASED");
    }

    @Test
    void historyIsKept() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(fv), "300.00"))));
        clock.advance(Duration.ofSeconds(1));
        release(id(p.get("allocations").get(0)), "Korekta kwoty").andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(1));
        allocate(id(p), List.of(row("SALES_INVOICE", id(fv), "615.00")), null).andExpect(status().isOk());

        JsonNode rows = invoiceAllocations(id(fv), "SALES_MANAGER");

        assertThat(rows.size()).isEqualTo(2);
        JsonNode newest = rows.get(0);
        JsonNode oldest = rows.get(1);
        assertThat(newest.get("status").asString()).isEqualTo("LIVE");
        assertThat(newest.get("amount").asString()).isEqualTo("615.00");
        assertThat(oldest.get("status").asString()).isEqualTo("RELEASED");
        assertThat(oldest.get("amount").asString()).isEqualTo("300.00");
        assertThat(oldest.get("origin").asString()).isEqualTo("USER");
        assertThat(oldest.get("releaseReason").asString()).isEqualTo("Korekta kwoty");
        assertThat(oldest.get("paymentId").asString()).isEqualTo(id(p));
        assertThat(oldest.get("paymentDate").asString()).isEqualTo(today.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_allocations WHERE invoice_id = ?::uuid",
                Integer.class, id(fv))).isEqualTo(2);
    }

    /** The entry point of an invoice's cancel (Task 7): every live allocation goes back to its payment. */
    @Test
    void releaseAllOnSalesInvoiceFreesEveryPayment() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode other = fv615(buyer);
        JsonNode p1 = paid(bankTo(buyer, "300.00", List.of(row("SALES_INVOICE", id(fv), "300.00"))));
        clock.advance(Duration.ofSeconds(1));
        JsonNode p2 = paid(bankTo(buyer, "415.00", List.of(row("SALES_INVOICE", id(fv), "315.00"),
                row("SALES_INVOICE", id(other), "100.00"))));
        clock.advance(Duration.ofSeconds(1));

        tx.executeWithoutResult(s -> {
            settlementLock.lock(seller);
            allocations.releaseAllOnSalesInvoice(invoiceRows.findById(UUID.fromString(id(fv))).orElseThrow(),
                    AllocationOrigin.INVOICE_CANCELLED, "Anulowanie faktury");
        });

        assertThat(settledOf(id(fv))).isEqualByComparingTo("0.00");
        assertThat(settledOf(id(other))).isEqualByComparingTo("100.00");
        assertThat(payment(id(p1)).get("unallocated").asString()).isEqualTo("300.00");
        assertThat(payment(id(p2)).get("unallocated").asString()).isEqualTo("315.00");
        assertThat(jdbc.queryForList("SELECT release_origin || ' ' || release_reason || ' ' || released_by_email"
                + " FROM payment_allocations WHERE invoice_id = ?::uuid", String.class, id(fv)))
                .containsOnly("INVOICE_CANCELLED Anulowanie faktury system");
        assertThat(invoiceAllocations(id(fv), FINANCE)).extracting(a -> a.get("status").asString())
                .containsOnly("RELEASED");
        // nothing live is left to release: a second call is a no-op
        tx.executeWithoutResult(s -> {
            settlementLock.lock(seller);
            allocations.releaseAllOnSalesInvoice(invoiceRows.findById(UUID.fromString(id(fv))).orElseThrow(),
                    AllocationOrigin.INVOICE_CANCELLED, "Anulowanie faktury");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE company_id = ?"
                + " AND action = 'ALLOCATION_RELEASED'", Integer.class, seller)).isEqualTo(2);
    }

    // ------------------------------------------------------------------------------------------ warnings

    @Test
    void splitPaymentInvoicePaidInCashWarns() throws Exception {
        JsonNode mpp = directInvoice(buyer, 5, "100.0000", "500.00", 14, true);
        String k1 = cashRegister("K1", today.minusDays(3), "0.00");
        Map<String, Object> kp = cash("IN", k1, "100.00", today);
        kp.put("purpose", "COUNTERPARTY");
        kp.put("counterpartyId", buyer.toString());
        kp.put("allocations", List.of(row("SALES_INVOICE", id(mpp), "100.00")));

        JsonNode refused = body(pay(kp).andExpect(status().isUnprocessableContent()));
        assertThat(refused.get("code").asString()).isEqualTo("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED");
        assertThat(refused.get("warnings").toString()).isEqualTo("[\"SPLIT_PAYMENT\"]");
        assertThat(paymentRows()).isZero();
        kp.put("acknowledgedWarnings", List.of("SPLIT_PAYMENT"));
        assertThat(paid(kp).get("warnings").toString()).isEqualTo("[\"SPLIT_PAYMENT\"]");

        // a bank transfer on the MPP invoice raises nothing
        JsonNode transfer = paid(bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(mpp), "100.00"))));
        assertThat(transfer.get("warnings").size()).isZero();
        // a later cash allocation on it asks again
        JsonNode unallocatedTransfer = paid(bank("IN", buyer, "50.00"));
        JsonNode cashLater = paid(withCounterparty(cash("IN", k1, "50.00", today)));
        allocate(id(cashLater), List.of(row("SALES_INVOICE", id(mpp), "50.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED"))
                .andExpect(jsonPath("$.warnings[0]").value("SPLIT_PAYMENT"));
        assertThat(body(allocate(id(cashLater), List.of(row("SALES_INVOICE", id(mpp), "50.00")),
                List.of("SPLIT_PAYMENT")).andExpect(status().isOk())).get("warnings").toString())
                .isEqualTo("[\"SPLIT_PAYMENT\"]");
        assertThat(unallocatedTransfer.get("warnings").size()).isZero();
    }

    private Map<String, Object> withCounterparty(Map<String, Object> in) {
        in.put("purpose", "COUNTERPARTY");
        in.put("counterpartyId", buyer.toString());
        return in;
    }

    /** Art. 19 Prawo przedsiębiorców counts the transaction: a small cash payment on an invoice above the limit warns. */
    @Test
    void cashLimitOnTargetPayable() throws Exception {
        JsonNode big = directInvoice(buyer, 13, "1000.0000", "13000.00", 14, false);
        assertThat(big.get("gross").asString()).isEqualTo("15990.00");
        String k1 = cashRegister("K1", today.minusDays(3), "0.00");
        Map<String, Object> kp = withCounterparty(cash("IN", k1, "100.00", today));
        kp.put("allocations", List.of(row("SALES_INVOICE", id(big), "100.00")));

        JsonNode refused = body(pay(kp).andExpect(status().isUnprocessableContent()));
        assertThat(refused.get("code").asString()).isEqualTo("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED");
        assertThat(refused.get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");
        assertThat(paymentRows()).isZero();
        kp.put("acknowledgedWarnings", List.of("CASH_LIMIT"));
        assertThat(paid(kp).get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");

        // the same through a later allocation: the KP alone raises nothing, its allocation does
        JsonNode plain = paid(withCounterparty(cash("IN", k1, "200.00", today)));
        assertThat(plain.get("warnings").size()).isZero();
        allocate(id(plain), List.of(row("SALES_INVOICE", id(big), "200.00")), null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_WARNINGS_NOT_ACKNOWLEDGED"))
                .andExpect(jsonPath("$.warnings[0]").value("CASH_LIMIT"));
        assertThat(allocationRows()).isEqualTo(1);
        JsonNode acknowledged = body(allocate(id(plain), List.of(row("SALES_INVOICE", id(big), "200.00")),
                List.of("CASH_LIMIT")).andExpect(status().isOk()));
        assertThat(acknowledged.get("warnings").toString()).isEqualTo("[\"CASH_LIMIT\"]");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM finance_audit WHERE entity_id = ?::uuid"
                + " AND action = 'WARNINGS_ACKNOWLEDGED'", Integer.class, id(plain))).isEqualTo(1);
        // a stored acknowledgement is not asked for again
        release(id(acknowledged.get("allocations").get(0)), "jeszcze raz").andExpect(status().isOk());
        allocate(id(plain), List.of(row("SALES_INVOICE", id(big), "200.00")), null).andExpect(status().isOk());
        // a buyer without NIP (a person) raises nothing
        UUID person = counterparty("Jan Kowalski", null, true, false);
        JsonNode personFv = directInvoice(person, 13, "1000.0000", "13000.00", 14, false);
        Map<String, Object> personKp = cash("IN", k1, "100.00", today);
        personKp.put("purpose", "COUNTERPARTY");
        personKp.put("counterpartyId", person.toString());
        personKp.put("allocations", List.of(row("SALES_INVOICE", id(personFv), "100.00")));
        assertThat(paid(personKp).get("warnings").size()).isZero();
    }

    // ------------------------------------------------------------------------------------------ proposal

    @Test
    void proposalEqualsAutoAllocate() throws Exception {
        JsonNode late = directInvoice(buyer, 5, "100.0000", "500.00", 30, false);
        JsonNode early = directInvoice(buyer, 5, "100.0000", "500.00", 7, false);
        JsonNode paidOff = fv615(buyer);
        paid(bankTo(buyer, "615.00", List.of(row("SALES_INVOICE", id(paidOff), "615.00"))));
        int rows = allocationRows();

        JsonNode plan = body(send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal", buyer)
                .param("direction", "IN").param("amount", "1000.00"), null, FINANCE).andExpect(status().isOk()));

        assertThat(plan.size()).isEqualTo(2);
        assertThat(plan.get(0).get("targetId").asString()).isEqualTo(id(early)); // due first
        assertThat(plan.get(0).get("targetNumber").asString()).isEqualTo(early.get("number").asString());
        assertThat(plan.get(0).get("targetType").asString()).isEqualTo("SALES_INVOICE");
        assertThat(plan.get(0).get("amount").asString()).isEqualTo("615.00");
        assertThat(plan.get(1).get("targetId").asString()).isEqualTo(id(late));
        assertThat(plan.get(1).get("amount").asString()).isEqualTo("385.00");
        assertThat(allocationRows()).isEqualTo(rows); // the proposal writes nothing

        Map<String, Object> in = bank("IN", buyer, "1000.00");
        in.put("autoAllocate", true);
        JsonNode p = paid(in);
        List<String> made = new ArrayList<>();
        for (JsonNode a : p.get("allocations")) {
            made.add(a.get("targetId").asString() + "=" + a.get("amount").asString());
        }
        List<String> proposed = new ArrayList<>();
        for (JsonNode r : plan) {
            proposed.add(r.get("targetId").asString() + "=" + r.get("amount").asString());
        }
        assertThat(made).containsExactlyInAnyOrderElementsOf(proposed);
        // what is left open is proposed next; OUT plans nothing until supplier invoices exist
        JsonNode rest = proposal(buyer, "?direction=IN&amount=500.00");
        assertThat(rest.size()).isEqualTo(1);
        assertThat(rest.get(0).get("targetId").asString()).isEqualTo(id(late));
        assertThat(rest.get(0).get("amount").asString()).isEqualTo("230.00");
        assertThat(proposal(buyer, "?direction=OUT&amount=10.00")).isEmpty();
    }

    @Test
    void proposalAmountValidatedAsText() throws Exception {
        fv615(buyer);
        for (String amount : List.of("1e9", "-1", "0", "0.001", " 1 000", "99999999999999", "")) {
            send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal", buyer)
                    .param("direction", "IN").param("amount", amount), null, FINANCE)
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal?direction=IN", buyer), null, FINANCE)
                .andExpect(status().isBadRequest());
        send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal?direction=SIDEWAYS&amount=1", buyer),
                null, FINANCE).andExpect(status().isBadRequest());
        send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal?direction=IN&amount=1", buyer), null,
                "WAREHOUSE_OPERATOR").andExpect(status().isForbidden());
        assertThat(proposal(buyer, "?direction=IN&amount=1").size()).isEqualTo(1);
    }

    @Test
    void descriptionOptionalWhenAllocated() throws Exception {
        JsonNode fv = fv615(buyer);
        Map<String, Object> rows = bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(fv), "100.00")));
        rows.remove("description");
        assertThat(paid(rows).get("description").isNull()).isTrue();

        Map<String, Object> auto = bank("IN", buyer, "100.00");
        auto.remove("description");
        auto.put("autoAllocate", true);
        assertThat(paid(auto).get("allocations").size()).isEqualTo(1);

        // nothing to allocate: the title is required again, nothing is stored
        UUID nobody = counterparty("Bez faktur", null, true, false);
        Map<String, Object> nothing = bank("IN", nobody, "100.00");
        nothing.remove("description");
        nothing.put("autoAllocate", true);
        int before = paymentRows();
        pay(nothing).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_INPUT_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("description"));
        nothing.remove("autoAllocate");
        pay(nothing).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("description"));
        assertThat(paymentRows()).isEqualTo(before);
        // with a title, an automatic plan that finds nothing leaves the payment unallocated
        nothing.put("description", "Zaliczka");
        nothing.put("autoAllocate", true);
        assertThat(paid(nothing).get("unallocated").asString()).isEqualTo("100.00");
        // and a later autoAllocate that finds nothing changes nothing
        JsonNode lone = paid(bank("IN", nobody, "5.00"));
        assertThat(body(send(post(BASE + "/payment-journal/{id}/allocations", id(lone)), Map.of("autoAllocate", true),
                FINANCE).andExpect(status().isOk())).get("allocated").asString()).isEqualTo("0.00");
    }

    // ------------------------------------------------------------------------------------------ access, views

    @Test
    void invoiceAllocationsRoles() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode p = paid(bankTo(buyer, "100.00", List.of(row("SALES_INVOICE", id(fv), "100.00"))));
        String allocation = id(p.get("allocations").get(0));

        for (String role : List.of("WAREHOUSE_SUPERVISOR", "COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER")) {
            assertThat(invoiceAllocations(id(fv), role).size()).as(role).isEqualTo(1);
        }
        for (String role : List.of("WAREHOUSE_OPERATOR", "PURCHASER")) {
            send(get(BASE + "/invoices/{id}/allocations", id(fv)), null, role).andExpect(status().isForbidden());
            send(post(BASE + "/payment-journal/{id}/allocations", id(p)), Map.of("autoAllocate", true), role)
                    .andExpect(status().isForbidden());
            send(post(BASE + "/payment-allocations/{id}/release", allocation), Map.of("reason", "x"), role)
                    .andExpect(status().isForbidden());
            send(get(BASE + "/settlements/counterparties/{id}/allocation-proposal?direction=IN&amount=1", buyer),
                    null, role).andExpect(status().isForbidden());
        }
        UUID other = UUID.randomUUID();
        for (String path : List.of("/invoices/{id}/allocations")) {
            mvc.perform(as(get(BASE + path, id(fv)), other, FINANCE)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
        mvc.perform(as(post(BASE + "/payment-allocations/{id}/release", allocation), other, FINANCE)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"cudze\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(as(post(BASE + "/payment-journal/{id}/allocations", id(p)), other, FINANCE)
                .contentType(MediaType.APPLICATION_JSON).content("{\"autoAllocate\":true}"))
                .andExpect(status().isNotFound());
        send(get(BASE + "/invoices/{id}/allocations", UUID.randomUUID()), null, FINANCE).andExpect(status().isNotFound());
        assertThat(settledOf(id(fv))).isEqualByComparingTo("100.00");
        // an operating role sees canRelease, nobody else reads it at all
        assertThat(invoiceAllocations(id(fv), "WAREHOUSE_SUPERVISOR").get(0).get("actions").get("canRelease")
                .asBoolean()).isTrue();
    }

    @Test
    void viewLoadsAllocationsWithConstantStatementCount() throws Exception {
        JsonNode fv = fv615(buyer);
        JsonNode pb = paid(bank("IN", buyer, "20.00"));
        paid(bankTo(buyer, "1.00", List.of(row("SALES_INVOICE", id(fv), "1.00"))));
        Map<String, Object> out = bank("OUT", buyer, "1.00");
        out.put("allocations", List.of(row("PAYMENT", id(pb), "1.00")));
        paid(out);
        int invoiceOne = statements.count(() -> quietly(BASE + "/invoices/" + id(fv) + "/allocations"));
        int paymentOne = statements.count(() -> quietly(BASE + "/payment-journal/" + id(pb)));

        for (int i = 0; i < 19; i++) {
            paid(bankTo(buyer, "1.00", List.of(row("SALES_INVOICE", id(fv), "1.00"))));
            paid(out);
        }
        int invoiceTwenty = statements.count(() -> quietly(BASE + "/invoices/" + id(fv) + "/allocations"));
        int paymentTwenty = statements.count(() -> quietly(BASE + "/payment-journal/" + id(pb)));

        assertThat(invoiceAllocations(id(fv), FINANCE).size()).isEqualTo(20);
        assertThat(payment(id(pb)).get("allocations").size()).isEqualTo(20);
        assertThat(invoiceTwenty).isEqualTo(invoiceOne);
        assertThat(paymentTwenty).isEqualTo(paymentOne);
    }

    private void quietly(String url) {
        try {
            send(get(url), null, FINANCE).andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
