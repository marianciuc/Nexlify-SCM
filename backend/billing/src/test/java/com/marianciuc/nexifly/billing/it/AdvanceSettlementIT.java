package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEventSchema;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Advance invoices (ZAL) and settlement invoices (ROZ) that deduct them FIFO (WS-3 Task 6; Review Focus 2). */
class AdvanceSettlementIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    // ------------------------------------------------------------------------------------------ helpers

    ResultActions advance(UUID orderId, String amountGross, LocalDate paidAt) throws Exception {
        String body = "{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\"%s%s}".formatted(orderId,
                amountGross == null ? "" : ",\"amountGross\":\"" + amountGross + "\"",
                paidAt == null ? "" : ",\"paidAt\":\"" + paidAt + "\"");
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    JsonNode invoicing(UUID orderId) throws Exception {
        return body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", orderId), seller, "SALES_MANAGER"))
                .andExpect(status().isOk()));
    }

    /** Payload of the last event of {@code type} on the order, checked against the event schema. */
    JsonNode lastEvent(UUID orderId, String type) throws Exception {
        List<String> payloads = jdbc.queryForList("""
                SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = ? ORDER BY seq DESC""",
                String.class, orderId, type);
        assertThat(payloads).isNotEmpty();
        JsonNode p = json.readTree(payloads.getFirst()).get("payload");
        assertThat(DirectInvoiceEventSchema.load().validate(type, p)).isEmpty();
        return p;
    }

    /** 10 × 100.00 at 23 %: net 1000.00, gross 1230.00. */
    Order order1230() {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        return o;
    }

    UUID onlyLine(Order o) {
        return o.lines.getFirst().orderLineId();
    }

    // ------------------------------------------------------------------------------------------ advance

    @Test
    void advanceGetsFzSeriesZalKindAndNoQuantity() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23"); // gross 1230.00
        o.line("B", "szt.", 5, 5, "100.0000", "500.00", "8");     // gross 540.00
        o.publish();
        LocalDate paidAt = TODAY.minusDays(1);

        JsonNode inv = body(advance(o.id, "1000.00", paidAt).andExpect(status().isCreated()));

        assertThat(inv.get("number").asString()).isEqualTo("FZ/" + period() + "/0001");
        assertThat(inv.get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(inv.get("faKind").asString()).isEqualTo("ZAL");
        assertThat(inv.get("saleDate").asString()).isEqualTo(paidAt.toString());
        assertThat(inv.get("gross").asString()).isEqualTo("1000.00");
        assertThat(inv.get("net").asString()).isEqualTo("847.46");  // 564.98 + 282.48
        assertThat(inv.get("vat").asString()).isEqualTo("152.54");  // 129.94 + 22.60
        JsonNode lines = inv.get("lines");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("name").asString()).isEqualTo("Zaliczka na poczet zamówienia " + o.number + " (23 %)");
        assertThat(lines.get(0).get("quantity").asString()).isEqualTo("1");
        assertThat(lines.get(0).get("unit").asString()).isEqualTo("usł.");
        assertThat(lines.get(0).get("vatCode").asString()).isEqualTo("23");
        assertThat(lines.get(0).get("gross").asString()).isEqualTo("694.92");
        assertThat(lines.get(0).get("net").asString()).isEqualTo("564.98");
        assertThat(lines.get(0).get("vat").asString()).isEqualTo("129.94");
        assertThat(lines.get(0).get("salesOrderLineId").isNull()).isTrue();
        assertThat(lines.get(1).get("name").asString()).isEqualTo("Zaliczka na poczet zamówienia " + o.number + " (8 %)");
        assertThat(lines.get(1).get("gross").asString()).isEqualTo("305.08");
        // the rate totals are the parts themselves (VAT from the gross), not a VAT recomputed from their nets
        assertThat(inv.get("totals").get(0).get("vat").asString()).isEqualTo("129.94");
        assertThat(inv.get("totals").get(1).get("vat").asString()).isEqualTo("22.60");
        assertThat(jdbc.queryForObject("SELECT advance_paid_at FROM invoices WHERE id = ?::uuid", LocalDate.class,
                inv.get("id").asString())).isEqualTo(paidAt);

        JsonNode invoicing = invoicing(o.id);
        assertThat(invoicing.get("lines")).isEmpty(); // an advance invoices no quantity
        assertThat(invoicing.get("advancesGross").asString()).isEqualTo("1000.00");
        assertThat(invoicing.get("advancesRemainingGross").asString()).isEqualTo("1000.00");
        assertThat(invoicing.get("coveredByAdvances").asBoolean()).isFalse();

        JsonNode event = lastEvent(o.id, "DirectInvoiceIssued");
        assertThat(event.get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(event.get("faKind").asString()).isEqualTo("ZAL");
        assertThat(event.get("lines")).isEmpty();
        assertThat(event.get("coveredByAdvances").asBoolean()).isFalse();
    }

    @Test
    void advanceAboveRemainingOrderGrossIs422() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.line("B", "szt.", 5, 5, "100.0000", "500.00", "8"); // order 1770.00
        o.publish();
        advance(o.id, "1000.00", TODAY).andExpect(status().isCreated());

        advance(o.id, "770.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        assertThat(sequence("FZ")).isEqualTo(1);

        advance(o.id, "770.00", TODAY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value("FZ/" + period() + "/0002"));
        assertThat(invoicing(o.id).get("coveredByAdvances").asBoolean()).isTrue();
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("1770.00");
        assertThat(lastEvent(o.id, "DirectInvoiceIssued").get("coveredByAdvances").asBoolean()).isTrue();
    }

    @Test
    void advanceOnDraftOrIssuedOrderIs409() throws Exception {
        Order o = order1230();
        for (String s : List.of("DRAFT", "ISSUED", "CLOSED", "CANCELLED")) {
            o.status = s;
            o.publish();
            advance(o.id, "100.00", TODAY).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_ORDER_STATUS_INVALID"));
        }
        assertThat(sequence("FZ")).isZero();
        o.status = "PARTIALLY_ISSUED";
        o.publish();
        advance(o.id, "100.00", TODAY).andExpect(status().isCreated());
    }

    @Test
    void futurePaidAtIs422() throws Exception {
        Order o = order1230().publish();

        advance(o.id, "100.00", TODAY.plusDays(1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_AMOUNT_INVALID"));
        for (String bad : new String[] {null, "0.00", "-5.00", "abc", "1.001"}) {
            advance(o.id, bad, TODAY).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_AMOUNT_INVALID"));
        }
        advance(o.id, "100.00", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_AMOUNT_INVALID"));
        assertThat(sequence("FZ")).isZero();

        advance(o.id, "100.00", TODAY).andExpect(status().isCreated());
    }

    // ------------------------------------------------------------------------------------------ settlement

    @Test
    void rozDeductsFifoNeverBelowZeroAndCarriesRemainder() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "615.00", TODAY).andExpect(status().isCreated()));
        assertThat(adv.get("net").asString()).isEqualTo("500.00");
        assertThat(adv.get("vat").asString()).isEqualTo("115.00");

        o.wz(onlyLine(o), 4, TODAY).publish();
        JsonNode roz1 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz1.get("kind").asString()).isEqualTo("DIRECT");
        assertThat(roz1.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz1.get("lines")).hasSize(1);
        assertThat(roz1.get("lines").get(0).get("net").asString()).isEqualTo("400.00");
        assertThat(roz1.get("lines").get(0).get("gross").asString()).isEqualTo("492.00");
        assertThat(roz1.get("totals").get(0).get("gross").asString()).isEqualTo("492.00"); // full delivered value
        assertThat(roz1.get("advanceDeductedGross").asString()).isEqualTo("492.00");
        assertThat(roz1.get("advances")).singleElement().satisfies(a -> {
            assertThat(a.get("advanceInvoiceId").asString()).isEqualTo(adv.get("id").asString());
            assertThat(a.get("number").asString()).isEqualTo(adv.get("number").asString());
            assertThat(a.get("deductedGross").asString()).isEqualTo("492.00");
        });
        assertThat(roz1.get("net").asString()).isEqualTo("0.00");
        assertThat(roz1.get("vat").asString()).isEqualTo("0.00");
        assertThat(roz1.get("gross").asString()).isEqualTo("0.00"); // never negative
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("123.00");

        o.wz(onlyLine(o), 6, TODAY).publish();
        JsonNode roz2 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz2.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz2.get("lines").get(0).get("gross").asString()).isEqualTo("738.00");
        assertThat(roz2.get("advanceDeductedGross").asString()).isEqualTo("123.00");
        List<java.util.Map<String, Object>> rows = jdbc.queryForList(
                "SELECT vat_code, gross, net, vat FROM invoice_advances WHERE invoice_id = ?::uuid", roz2.get("id").asString());
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.get("vat_code")).isEqualTo("23");
            assertThat(r.get("gross").toString()).isEqualTo("123.00");
            assertThat(r.get("net").toString()).isEqualTo("100.00"); // 600.00 net − 500.00 net due
            assertThat(r.get("vat").toString()).isEqualTo("23.00");  // 138.00 VAT − 115.00 VAT due
        });
        assertThat(roz2.get("net").asString()).isEqualTo("500.00");
        assertThat(roz2.get("vat").asString()).isEqualTo("115.00");
        assertThat(roz2.get("gross").asString()).isEqualTo("615.00");
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("0.00");
    }

    @Test
    void afterAdvancesAreConsumedNextInvoiceIsPlainVat() throws Exception {
        Order o = order1230().publish();
        advance(o.id, "123.00", TODAY).andExpect(status().isCreated());
        o.wz(onlyLine(o), 5, TODAY).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("gross").asString()).isEqualTo("492.00"); // 615.00 − 123.00

        o.wz(onlyLine(o), 5, TODAY).publish();
        JsonNode vat = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(vat.get("faKind").asString()).isEqualTo("VAT");
        assertThat(vat.get("advances")).isEmpty();
        assertThat(vat.get("advanceDeductedGross").asString()).isEqualTo("0.00");
        assertThat(vat.get("gross").asString()).isEqualTo("615.00");
    }

    @Test
    void closedOrderWithUnusedAdvanceReportsRemainder() throws Exception {
        Order o = order1230().publish();
        advance(o.id, "615.00", TODAY).andExpect(status().isCreated());
        o.wz(onlyLine(o), 4, TODAY);
        o.status = "CLOSED";
        o.publish();

        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.faKind").value("ROZ"))
                .andExpect(jsonPath("$.gross").value("0.00"));

        JsonNode invoicing = invoicing(o.id);
        assertThat(invoicing.get("advancesGross").asString()).isEqualTo("615.00");
        assertThat(invoicing.get("advancesRemainingGross").asString()).isEqualTo("123.00");
        assertThat(invoicing.get("coveredByAdvances").asBoolean()).isFalse();
    }

    @Test
    void fullyCoveredOrderRefusesDirect409AndEventSaysCovered() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "1230.00", TODAY).andExpect(status().isCreated()));
        assertThat(lastEvent(o.id, "DirectInvoiceIssued").get("coveredByAdvances").asBoolean()).isTrue();
        assertThat(invoicing(o.id).get("coveredByAdvances").asBoolean()).isTrue();

        o.wz(onlyLine(o), 10, TODAY).publish();
        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_ORDER_COVERED_BY_ADVANCES"));
        assertThat(sequence("FV")).isZero();

        // cancelling the advance uncovers the order: the cancel event carries the coverage after the change
        cancel(adv.get("id").asString()).andExpect(status().isOk());
        JsonNode cancelled = lastEvent(o.id, "DirectInvoiceCancelled");
        assertThat(cancelled.get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(cancelled.get("lines")).isEmpty();
        assertThat(cancelled.get("coveredByAdvances").asBoolean()).isFalse();
        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.faKind").value("VAT"));
    }

    @Test
    void cancellingARejectedAdvanceKeepsTheCoverageOfTheOthers() throws Exception {
        Order o = order1230().publish();
        JsonNode rejected = body(advance(o.id, "500.00", TODAY).andExpect(status().isCreated()));
        // a state the API no longer produces (a new advance beside a rejected one is refused, review follow-up N2):
        // the replacement is issued while the first one is out of the way, then the first one is put back as REJECTED
        String id = rejected.get("id").asString();
        String issued = jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?::uuid", String.class, id);
        jdbc.update("UPDATE invoices SET status = 'CANCELLED' WHERE id = ?::uuid", id);
        advance(o.id, "1230.00", TODAY).andExpect(status().isCreated());
        jdbc.update("UPDATE invoices SET status = ?, ksef_status = 'REJECTED' WHERE id = ?::uuid", issued, id);

        cancel(rejected.get("id").asString()).andExpect(status().isOk());

        assertThat(lastEvent(o.id, "DirectInvoiceCancelled").get("coveredByAdvances").asBoolean()).isTrue();
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("1230.00");
    }

    @Test
    void rozWaitsForAdvanceStillPendingInKsef409() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "615.00", TODAY).andExpect(status().isCreated()));
        o.wz(onlyLine(o), 4, TODAY).publish();

        for (String ksef : List.of("PENDING", "SENT")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, adv.get("id").asString());
            issue(o.id, "DIRECT").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
        }
        assertThat(sequence("FV")).isZero();

        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", adv.get("id").asString());
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        cancel(roz.get("id").asString()).andExpect(status().isOk());

        // a REJECTED advance is not deducted, yet it may be sent again: no invoice until it is resolved (review F1)
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED', ksef_error_code = 'KSEF_UNREACHABLE' "
                + "WHERE id = ?::uuid", adv.get("id").asString());
        int fv = sequence("FV");
        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(adv.get("number").asString())));
        assertThat(sequence("FV")).isEqualTo(fv);

        // cancelled: the next invoice is a plain VAT invoice
        cancel(adv.get("id").asString()).andExpect(status().isOk());
        JsonNode vat = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(vat.get("faKind").asString()).isEqualTo("VAT");
        assertThat(vat.get("gross").asString()).isEqualTo("492.00");
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("0.00");
    }

    // ------------------------------------------------------------------------------------------ review F1, M3

    ResultActions correct(String invoiceId, String body) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** Scenario A: a VAT invoice of 6 pcs exists; an advance may only take what is left (4 pcs = 492.00). */
    @Test
    void advanceIsCappedByWhatIsLeftToInvoice() throws Exception {
        Order o = order1230().publish();
        o.wz(onlyLine(o), 6, TODAY).publish();
        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("738.00"));

        for (String tooMuch : List.of("1230.00", "492.01")) {
            advance(o.id, tooMuch, TODAY).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("492.00")));
        }
        assertThat(sequence("FZ")).isZero();
        advance(o.id, "492.00", TODAY).andExpect(status().isCreated());
        advance(o.id, "0.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));

        // the rest is settled against the advance, not refused as covered
        o.wz(onlyLine(o), 4, TODAY).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("advanceDeductedGross").asString()).isEqualTo("492.00");
        assertThat(roz.get("gross").asString()).isEqualTo("0.00");
    }

    /** Scenario A with a settlement invoice: what a ROZ deducted is not counted twice, what it left due is. */
    @Test
    void advanceCapCountsWhatASettlementLeftDueNotWhatItDeducted() throws Exception {
        Order o = order1230().publish();
        advance(o.id, "246.00", TODAY).andExpect(status().isCreated());
        o.wz(onlyLine(o), 4, TODAY).publish();
        // 492.00 delivered: 246.00 from the advance, 246.00 due
        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("246.00"));

        // 1230.00 − 246.00 due − 246.00 advance = 738.00
        advance(o.id, "738.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        advance(o.id, "738.00", TODAY).andExpect(status().isCreated());
    }

    /** A correction that lowers a VAT invoice frees room for an advance. */
    @Test
    void correctionLoweringAVatInvoiceFreesRoomForAnAdvance() throws Exception {
        Order o = order1230().publish();
        o.wz(onlyLine(o), 10, TODAY).publish();
        JsonNode vat = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        advance(o.id, "0.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));

        correct(vat.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"6"}]}"""
                .formatted(vat.get("lines").get(0).get("id").asString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("-492.00"));

        advance(o.id, "492.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        advance(o.id, "492.00", TODAY).andExpect(status().isCreated());
    }

    /**
     * Review follow-up N1: cancelling a correction that lowered a VAT invoice invoices its amount again; refused once an
     * advance took the room it freed (KSeF off: NOT_APPLICABLE, and a REJECTED correction alike).
     */
    @Test
    void cancellingAReducingCorrectionWhoseRoomAnAdvanceTookIsRefused() throws Exception {
        Order o = order1230().publish();
        o.wz(onlyLine(o), 10, TODAY).publish();
        JsonNode vat = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        JsonNode kor = body(correct(vat.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"6"}]}"""
                .formatted(vat.get("lines").get(0).get("id").asString()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("-492.00")));
        JsonNode adv = body(advance(o.id, "492.00", TODAY).andExpect(status().isCreated()));

        for (String ksef : List.of("NOT_APPLICABLE", "REJECTED")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, kor.get("id").asString());
            cancel(kor.get("id").asString()).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(
                            kor.get("number").asString())));
        }
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?::uuid", String.class,
                kor.get("id").asString())).isNotEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT credited_amount FROM invoices WHERE id = ?::uuid",
                java.math.BigDecimal.class, vat.get("id").asString())).isEqualByComparingTo("492.00");

        // the advance gone, the room is free again: the correction can be cancelled
        cancel(adv.get("id").asString()).andExpect(status().isOk());
        cancel(kor.get("id").asString()).andExpect(status().isOk());
        advance(o.id, "0.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
    }

    /** Review follow-up N1, positive case: no advance took the room, the reducing correction is cancelled. */
    @Test
    void cancellingAReducingCorrectionWithNoAdvanceIsAllowed() throws Exception {
        Order o = order1230().publish();
        o.wz(onlyLine(o), 10, TODAY).publish();
        JsonNode vat = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        JsonNode kor = body(correct(vat.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"6"}]}"""
                .formatted(vat.get("lines").get(0).get("id").asString())).andExpect(status().isCreated()));

        cancel(kor.get("id").asString()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        advance(o.id, "0.01", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
    }

    /**
     * Review follow-up N2: while an advance of the order is REJECTED in KSeF (and not cancelled) no new advance is
     * issued: it would take the room the rejected one needs when it is sent again.
     */
    @Test
    void noNewAdvanceBesideARejectedOne() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "500.00", TODAY).andExpect(status().isCreated()));
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED', ksef_error_code = 'KSEF_UNREACHABLE' "
                + "WHERE id = ?::uuid", adv.get("id").asString());
        int fz = sequence("FZ");

        advance(o.id, "100.00", TODAY).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(adv.get("number").asString())));
        assertThat(sequence("FZ")).isEqualTo(fz);

        cancel(adv.get("id").asString()).andExpect(status().isOk());
        advance(o.id, "1230.00", TODAY).andExpect(status().isCreated());
    }

    /** Scenario B: a rejected advance (the ledger ignores it) blocks VAT and ROZ until it is resolved. */
    @Test
    void rejectedAdvanceBlocksTheFinalInvoiceUntilSentAgainOrCancelled() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "369.00", TODAY).andExpect(status().isCreated()));
        o.wz(onlyLine(o), 10, TODAY).publish();
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED', ksef_error_code = 'KSEF_UNREACHABLE' "
                + "WHERE id = ?::uuid", adv.get("id").asString());

        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        assertThat(sequence("FV")).isZero();

        // KSeF took it on a retry (simulated): it counts again and the final invoice settles it
        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED', ksef_error_code = NULL WHERE id = ?::uuid",
                adv.get("id").asString());
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("advanceDeductedGross").asString()).isEqualTo("369.00");
        assertThat(roz.get("gross").asString()).isEqualTo("861.00");
    }

    /** A KOR_ZAL still on its way to KSeF, or rejected by it, blocks VAT and ROZ of the order. */
    @Test
    void unsettledAdvanceCorrectionBlocksTheNextInvoice() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "615.00", TODAY).andExpect(status().isCreated()));
        JsonNode korZal = body(correct(adv.get("id").asString(), """
                {"reason":"Obniżenie","lines":[{"invoiceLineId":"%s","unitPriceNet":"400.0000"}]}"""
                .formatted(adv.get("lines").get(0).get("id").asString())).andExpect(status().isCreated()));
        o.wz(onlyLine(o), 4, TODAY).publish();

        for (String ksef : List.of("PENDING", "SENT")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, korZal.get("id").asString());
            issue(o.id, "DIRECT").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
        }
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED' WHERE id = ?::uuid", korZal.get("id").asString());
        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        assertThat(sequence("FV")).isZero();

        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", korZal.get("id").asString());
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("advanceDeductedGross").asString()).isEqualTo("492.00");
    }

    /**
     * Review M3: a ROZ references in its FA(3) every counting advance issued before it, also one it deducted nothing
     * from; that advance cannot be cancelled while the ROZ is live. One issued after the ROZ can.
     */
    @Test
    void advanceReferencedByALaterSettlementWithNothingDeductedIsNotCancellable() throws Exception {
        Order o = order1230().publish();
        String first = body(advance(o.id, "123.00", TODAY).andExpect(status().isCreated())).get("id").asString();
        String second = body(advance(o.id, "246.00", TODAY).andExpect(status().isCreated())).get("id").asString();
        o.wz(onlyLine(o), 1, TODAY).publish(); // 123.00: all of it from the first advance
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("advances")).singleElement()
                .satisfies(a -> assertThat(a.get("advanceInvoiceId").asString()).isEqualTo(first));
        String third = body(advance(o.id, "123.00", TODAY).andExpect(status().isCreated())).get("id").asString();

        cancel(second).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("references")));
        read(second).andExpect(jsonPath("$.actions.canCancel").value(false));
        JsonNode list = body(mvc.perform(as(get(BASE + "/direct-invoices").param("salesOrderId", o.id.toString()),
                seller, "SALES_MANAGER")).andExpect(status().isOk()));
        assertThat(list.get("content")).hasSize(4);
        for (JsonNode row : list.get("content")) {
            String id = row.get("id").asString();
            if (id.equals(second) || id.equals(first)) {
                assertThat(row.get("actions").get("canCancel").asBoolean()).as(id).isFalse();
            }
            if (id.equals(third)) {
                assertThat(row.get("actions").get("canCancel").asBoolean()).as(id).isTrue();
            }
        }
        cancel(third).andExpect(status().isOk()); // issued after the ROZ: not referenced

        cancel(roz.get("id").asString()).andExpect(status().isOk());
        read(second).andExpect(jsonPath("$.actions.canCancel").value(true));
        cancel(second).andExpect(status().isOk());
    }

    @Test
    void cancelAdvanceDeductedByRozIs409() throws Exception {
        Order o = order1230().publish();
        String adv = body(advance(o.id, "615.00", TODAY).andExpect(status().isCreated())).get("id").asString();
        o.wz(onlyLine(o), 4, TODAY).publish();
        String roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();

        cancel(adv).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"));
        read(adv).andExpect(status().isOk()).andExpect(jsonPath("$.actions.canCancel").value(false))
                .andExpect(jsonPath("$.status").value("ISSUED"));

        cancel(roz).andExpect(status().isOk());
        read(adv).andExpect(jsonPath("$.actions.canCancel").value(true));
        cancel(adv).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void cancelRozFreesItsDeductions() throws Exception {
        Order o = order1230().publish();
        advance(o.id, "615.00", TODAY).andExpect(status().isCreated());
        o.wz(onlyLine(o), 4, TODAY).publish();
        String roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("123.00");

        cancel(roz).andExpect(status().isOk());

        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("615.00");
        // the cancelled ROZ still shows what it had deducted
        read(roz).andExpect(jsonPath("$.advanceDeductedGross").value("492.00"));
        JsonNode again = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(again.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(again.get("advanceDeductedGross").asString()).isEqualTo("492.00");
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("123.00");
    }

    @Test
    void twoAdvancesAreDeductedOldestFirst() throws Exception {
        Order o = order1230().publish();
        String first = body(advance(o.id, "123.00", TODAY).andExpect(status().isCreated())).get("id").asString();
        String second = body(advance(o.id, "246.00", TODAY).andExpect(status().isCreated())).get("id").asString();
        o.wz(onlyLine(o), 2, TODAY).publish(); // 246.00 gross

        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz.get("advances")).hasSize(2);
        assertThat(roz.get("advances").get(0).get("advanceInvoiceId").asString()).isEqualTo(first);
        assertThat(roz.get("advances").get(0).get("deductedGross").asString()).isEqualTo("123.00");
        assertThat(roz.get("advances").get(1).get("advanceInvoiceId").asString()).isEqualTo(second);
        assertThat(roz.get("advances").get(1).get("deductedGross").asString()).isEqualTo("123.00");
        assertThat(roz.get("gross").asString()).isEqualTo("0.00");
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("123.00");
    }

    /**
     * Review fix: at 23 % an advance of 247.24 (201.01 + 46.23) against units of 100.50 net (VAT 23.12 HALF_UP,
     * gross 123.62). Taking the advance's exact remaining net/VAT (100.51 + 23.11) would leave the second ROZ due
     * net −0.01 and VAT +0.01 at gross 0.00; deduction is exact in gross, its net/VAT follow the invoice.
     */
    @Test
    void rozOfTwoUnitsAgainstDriftedAdvanceIsDueZeroInNetAndVat() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "100.5000", "1005.00", "23");
        o.publish();
        advance(o.id, "247.24", TODAY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.net").value("201.01")).andExpect(jsonPath("$.vat").value("46.23"));

        List<String> roz = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            o.wz(l, 1, TODAY).publish();
            JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
            assertThat(inv.get("faKind").asString()).isEqualTo("ROZ");
            assertThat(inv.get("lines").get(0).get("vat").asString()).isEqualTo("23.12");
            assertThat(inv.get("advanceDeductedGross").asString()).isEqualTo("123.62");
            roz.add(inv.get("id").asString());
        }
        for (String id : roz) {
            java.util.Map<String, Object> row = jdbc.queryForMap(
                    "SELECT net_amount, vat_amount, gross_amount FROM invoices WHERE id = ?::uuid", id);
            assertThat(row.get("net_amount").toString()).as(id).isEqualTo("0.00");
            assertThat(row.get("vat_amount").toString()).as(id).isEqualTo("0.00");
            assertThat(row.get("gross_amount").toString()).as(id).isEqualTo("0.00");
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM invoice_advances a JOIN invoices i ON i.id = a.invoice_id
                WHERE i.issuer_company_id = ? AND (a.net < 0 OR a.vat < 0 OR a.net + a.vat <> a.gross)""",
                Integer.class, seller)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT sum(a.gross) FROM invoice_advances a JOIN invoices i ON i.id = a.invoice_id
                WHERE i.issuer_company_id = ?""", java.math.BigDecimal.class, seller)).isEqualByComparingTo("247.24");
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("0.00");

        // the used-up advance is gone: the next unit is a plain VAT invoice
        o.wz(l, 1, TODAY).publish();
        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.faKind").value("VAT"))
                .andExpect(jsonPath("$.gross").value("123.62"));
    }

    @Test
    void advanceOnOrderWithoutValueIs422() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 1, 1, "0.0000", "0.00", "23");
        o.publish();

        advance(o.id, "1.00", TODAY).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("no value")));
        assertThat(sequence("FZ")).isZero();
    }

    /**
     * Review round 2: one advance of 569.46 (462.98 + 106.48) settled by three single-line ROZ of 87.77, 144.60 and
     * 230.59 net. The advance's remaining net/VAT drifts from the exact split; every ROZ must still be due 0.00 in
     * gross, net and VAT, with no row negative or above its gross.
     */
    @Test
    void threeSettlementsOfADriftedAdvanceStayAtZero() throws Exception {
        Order o = new Order();
        UUID a = o.line("A", "szt.", 1, 1, "87.7700", "87.77", "23");
        UUID b = o.line("B", "szt.", 1, 1, "144.6000", "144.60", "23");
        UUID c = o.line("C", "szt.", 1, 1, "230.5900", "230.59", "23");
        o.line("D", "szt.", 1, 1, "100.0000", "100.00", "23"); // keeps the order above the advance
        o.publish();
        advance(o.id, "569.46", TODAY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.net").value("462.98")).andExpect(jsonPath("$.vat").value("106.48"));

        List<String> roz = new java.util.ArrayList<>();
        List<String> grossOfLine = List.of("107.96", "177.86", "283.63");
        List<UUID> lines = List.of(a, b, c);
        for (int i = 0; i < 3; i++) {
            o.wz(lines.get(i), 1, TODAY).publish();
            JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
            assertThat(inv.get("faKind").asString()).isEqualTo("ROZ");
            assertThat(inv.get("advanceDeductedGross").asString()).isEqualTo(grossOfLine.get(i));
            roz.add(inv.get("id").asString());
        }
        for (String id : roz) {
            java.util.Map<String, Object> row = jdbc.queryForMap(
                    "SELECT net_amount, vat_amount, gross_amount FROM invoices WHERE id = ?::uuid", id);
            assertThat(row.get("net_amount").toString()).as(id).isEqualTo("0.00");
            assertThat(row.get("vat_amount").toString()).as(id).isEqualTo("0.00");
            assertThat(row.get("gross_amount").toString()).as(id).isEqualTo("0.00");
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM invoice_advances a JOIN invoices i ON i.id = a.invoice_id
                WHERE i.issuer_company_id = ? AND (a.net < 0 OR a.net > a.gross OR a.net + a.vat <> a.gross)""",
                Integer.class, seller)).isZero();
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("0.01");
    }
}
