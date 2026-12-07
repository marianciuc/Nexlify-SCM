package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEventSchema;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Line-level corrections (DIRECT_CORRECTION) and the correction proposal (WS-3 Task 7; Review Focus 1). */
class DirectCorrectionIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    // ------------------------------------------------------------------------------------------ helpers

    ResultActions correct(String invoiceId, String body) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** One line to {@code quantity}, reason "Zwrot". */
    ResultActions correctQty(String invoiceId, String lineId, String quantity) throws Exception {
        return correct(invoiceId, """
                {"reason":"Zwrot towaru","lines":[{"invoiceLineId":"%s","quantity":"%s"}]}""".formatted(lineId, quantity));
    }

    ResultActions proposal(String invoiceId) throws Exception {
        return mvc.perform(as(get(BASE + "/direct-invoices/{id}/correction-proposal", invoiceId), seller, "SALES_MANAGER"));
    }

    ResultActions advance(UUID orderId, String amountGross) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"%s\",\"paidAt\":\"%s\"}"
                        .formatted(orderId, amountGross, TODAY)));
    }

    JsonNode invoicing(UUID orderId) throws Exception {
        return body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", orderId), seller, "SALES_MANAGER"))
                .andExpect(status().isOk()));
    }

    int invoicedBase(UUID orderId, UUID orderLineId) throws Exception {
        for (JsonNode l : invoicing(orderId).get("lines")) {
            if (l.get("orderLineId").asString().equals(orderLineId.toString())) {
                return l.get("invoicedBase").asInt();
            }
        }
        return 0;
    }

    JsonNode lastEvent(UUID orderId, String type) throws Exception {
        List<String> payloads = jdbc.queryForList("""
                SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = ? ORDER BY seq DESC""",
                String.class, orderId, type);
        assertThat(payloads).isNotEmpty();
        JsonNode p = json.readTree(payloads.getFirst()).get("payload");
        assertThat(DirectInvoiceEventSchema.load().validate(type, p)).isEmpty();
        return p;
    }

    BigDecimal credited(String invoiceId) {
        return jdbc.queryForObject("SELECT credited_amount FROM invoices WHERE id = ?::uuid", BigDecimal.class, invoiceId);
    }

    static String lineId(JsonNode inv, int i) {
        return inv.get("lines").get(i).get("id").asString();
    }

    static String id(JsonNode inv) {
        return inv.get("id").asString();
    }

    /** 5 × 10.0000 at 23 %, all issued, one FV (net 50.00, VAT 11.50). */
    record Fv(Order order, UUID orderLine, JsonNode invoice) {
    }

    Fv fiveAtTen() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 5, 5, "10.0000", "50.00", "23");
        o.wz(l, 5, TODAY).publish();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        return new Fv(o, l, inv);
    }

    /** 10 × 100.0000 at 23 %: net 1000.00, gross 1230.00. */
    Order order1230() {
        Order o = new Order();
        o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        return o;
    }

    private static DomainException unavailable() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
    }

    // ------------------------------------------------------------------------------------------ issue

    @Test
    void correctionGetsFkSeriesAndKorFaKind() throws Exception {
        Fv fv = fiveAtTen();

        JsonNode c = body(correctQty(id(fv.invoice()), lineId(fv.invoice(), 0), "3").andExpect(status().isCreated()));

        assertThat(c.get("number").asString()).isEqualTo("FK/" + period() + "/00001");
        assertThat(c.get("kind").asString()).isEqualTo("DIRECT_CORRECTION");
        assertThat(c.get("faKind").asString()).isEqualTo("KOR");
        assertThat(c.get("status").asString()).isEqualTo("ISSUED");
        assertThat(c.get("correctsInvoiceId").asString()).isEqualTo(id(fv.invoice()));
        assertThat(c.get("correctsNumber").asString()).isEqualTo(fv.invoice().get("number").asString());
        assertThat(c.get("reason").asString()).isEqualTo("Zwrot towaru");
        assertThat(c.get("salesOrderId").asString()).isEqualTo(fv.order().id.toString());
        assertThat(c.get("buyer").get("name").asString()).isEqualTo(fv.invoice().get("buyer").get("name").asString());
        assertThat(c.get("net").asString()).isEqualTo("-20.00");
        assertThat(c.get("vat").asString()).isEqualTo("-4.60");
        assertThat(c.get("gross").asString()).isEqualTo("-24.60");
        JsonNode row = c.get("lines").get(0);
        assertThat(row.get("correctsLineId").asString()).isEqualTo(lineId(fv.invoice(), 0));
        assertThat(fv.invoice().get("lines").get(0).get("correctsLineId").isNull()).isTrue();
        assertThat(row.get("quantity").asString()).isEqualTo("3");
        assertThat(row.get("net").asString()).isEqualTo("30.00");
        assertThat(row.get("vat").asString()).isEqualTo("6.90");
        assertThat(row.get("beforeQuantity").asString()).isEqualTo("5");
        assertThat(row.get("beforeUnitPriceNet").asString()).isEqualTo("10.0000");
        assertThat(row.get("beforeVatCode").asString()).isEqualTo("23");
        assertThat(row.get("beforeNet").asString()).isEqualTo("50.00");
        assertThat(row.get("salesOrderLineId").asString()).isEqualTo(fv.orderLine().toString());
        assertThat(c.get("totals")).singleElement().satisfies(t -> {
            assertThat(t.get("net").asString()).isEqualTo("-20.00");
            assertThat(t.get("vat").asString()).isEqualTo("-4.60");
            assertThat(t.get("gross").asString()).isEqualTo("-24.60");
        });
        assertThat(c.get("actions").get("canCorrect").asBoolean()).isFalse();
        assertThat(c.get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(sequence("FK")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT base_quantity FROM invoice_lines WHERE id = ?::uuid", Integer.class,
                row.get("id").asString())).isEqualTo(3); // the state after the correction
        assertThat(jdbc.queryForObject("SELECT corrects_line_id::text FROM invoice_lines WHERE id = ?::uuid",
                String.class, row.get("id").asString())).isEqualTo(lineId(fv.invoice(), 0));

        JsonNode original = body(read(id(fv.invoice())));
        assertThat(original.get("corrections")).singleElement()
                .satisfies(r -> assertThat(r.get("gross").asString()).isEqualTo("-24.60"));
        assertThat(original.get("actions").get("canCorrect").asBoolean()).isTrue();
        assertThat(original.get("actions").get("canCancel").asBoolean()).isFalse(); // it has a correction
    }

    @Test
    void originalCreditedAmountGrowsBySignedGross() throws Exception {
        Fv fv = fiveAtTen();
        correctQty(id(fv.invoice()), lineId(fv.invoice(), 0), "3").andExpect(status().isCreated());
        assertThat(credited(id(fv.invoice()))).isEqualByComparingTo("24.60");

        // a second correction starts from the state after the first: 3 pcs at a higher price, 36.00 net
        JsonNode up = body(correct(id(fv.invoice()), """
                {"reason":"Błąd ceny","lines":[{"invoiceLineId":"%s","unitPriceNet":"12.0000"}]}"""
                .formatted(lineId(fv.invoice(), 0))).andExpect(status().isCreated()));

        assertThat(up.get("number").asString()).isEqualTo("FK/" + period() + "/00002");
        JsonNode row = up.get("lines").get(0);
        assertThat(row.get("beforeQuantity").asString()).isEqualTo("3");
        assertThat(row.get("beforeNet").asString()).isEqualTo("30.00");
        assertThat(row.get("quantity").asString()).isEqualTo("3");
        assertThat(row.get("unitPriceNet").asString()).isEqualTo("12.0000");
        assertThat(row.get("net").asString()).isEqualTo("36.00");
        assertThat(up.get("net").asString()).isEqualTo("6.00");
        assertThat(up.get("vat").asString()).isEqualTo("1.38"); // 8.28 − 6.90
        assertThat(up.get("gross").asString()).isEqualTo("7.38");
        assertThat(credited(id(fv.invoice()))).isEqualByComparingTo("17.22"); // 24.60 − 7.38
        // a price change moves no quantity
        assertThat(lastEvent(fv.order().id, "DirectInvoiceIssued").get("lines")).isEmpty();
        assertThat(invoicedBase(fv.order().id, fv.orderLine())).isEqualTo(3);
    }

    @Test
    void correctionEventCarriesSignedBaseDelta() throws Exception {
        Order o = new Order();
        UUID pieces = o.line("A", "szt.", 5, 5, "10.0000", "50.00", "23");
        UUID cartons = o.line("B", "karton", 5, 60, "120.0000", "600.00", "23"); // 12 pcs a carton
        o.wz(pieces, 5, TODAY).wz(cartons, 24, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        JsonNode carton = fv.get("lines").get(1);
        assertThat(carton.get("quantity").asString()).isEqualTo("2");
        assertThat(carton.get("unit").asString()).isEqualTo("karton");

        // 0.1 carton is 1.2 pcs: not a whole number of base units
        correctQty(id(fv), carton.get("id").asString(), "0.1").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_QUANTITY_INVALID"));

        JsonNode c = body(correct(id(fv), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"3"},{"invoiceLineId":"%s","quantity":"1"}]}"""
                .formatted(lineId(fv, 0), carton.get("id").asString())).andExpect(status().isCreated()));

        assertThat(c.get("lines").get(1).get("net").asString()).isEqualTo("120.00"); // 240.00 × 1 / 2
        JsonNode event = lastEvent(o.id, "DirectInvoiceIssued");
        assertThat(event.get("kind").asString()).isEqualTo("DIRECT_CORRECTION");
        assertThat(event.get("faKind").asString()).isEqualTo("KOR");
        assertThat(event.get("invoiceId").asString()).isEqualTo(id(c));
        assertThat(event.get("gross").get("amount").asString()).isEqualTo(c.get("gross").asString());
        assertThat(event.get("lines")).hasSize(2);
        assertThat(event.get("lines").get(0).get("orderLineId").asString()).isEqualTo(pieces.toString());
        assertThat(event.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(-2);
        assertThat(event.get("lines").get(1).get("orderLineId").asString()).isEqualTo(cartons.toString());
        assertThat(event.get("lines").get(1).get("baseQuantity").asInt()).isEqualTo(-12);
        assertThat(invoicedBase(o.id, pieces)).isEqualTo(3);
        assertThat(invoicedBase(o.id, cartons)).isEqualTo(12);

        // the next invoice takes the returned carton back from 12 on: (12, 24] of 600.00 / 60 = 120.00
        JsonNode next = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(next.get("lines")).hasSize(2);
        assertThat(next.get("lines").get(1).get("quantity").asString()).isEqualTo("1");
        assertThat(next.get("lines").get(1).get("net").asString()).isEqualTo("120.00");
    }

    @Test
    void advanceCorrectionIsKorZalAndUpdatesCoverage() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "1230.00").andExpect(status().isCreated()));
        assertThat(invoicing(o.id).get("coveredByAdvances").asBoolean()).isTrue();

        JsonNode c = body(correct(id(adv), """
                {"reason":"Obniżenie zaliczki","lines":[{"invoiceLineId":"%s","unitPriceNet":"500.0000"}]}"""
                .formatted(lineId(adv, 0))).andExpect(status().isCreated()));

        assertThat(c.get("faKind").asString()).isEqualTo("KOR_ZAL");
        assertThat(c.get("number").asString()).isEqualTo("FK/" + period() + "/00001");
        assertThat(c.get("net").asString()).isEqualTo("-500.00");
        assertThat(c.get("vat").asString()).isEqualTo("-115.00");
        assertThat(c.get("gross").asString()).isEqualTo("-615.00");
        assertThat(c.get("lines").get(0).get("beforeNet").asString()).isEqualTo("1000.00");
        assertThat(c.get("lines").get(0).get("gross").asString()).isEqualTo("615.00");
        assertThat(c.get("totals").get(0).get("gross").asString()).isEqualTo("-615.00");
        JsonNode event = lastEvent(o.id, "DirectInvoiceIssued");
        assertThat(event.get("kind").asString()).isEqualTo("DIRECT_CORRECTION");
        assertThat(event.get("faKind").asString()).isEqualTo("KOR_ZAL");
        assertThat(event.get("lines")).isEmpty();
        assertThat(event.get("coveredByAdvances").asBoolean()).isFalse();
        JsonNode invoicing = invoicing(o.id);
        assertThat(invoicing.get("advancesGross").asString()).isEqualTo("615.00");
        assertThat(invoicing.get("advancesRemainingGross").asString()).isEqualTo("615.00");
        assertThat(invoicing.get("coveredByAdvances").asBoolean()).isFalse();
        assertThat(credited(id(adv))).isEqualByComparingTo("615.00");

        // cancelling the KOR_ZAL restores the advance and the coverage
        cancel(id(c)).andExpect(status().isOk());
        JsonNode cancelled = lastEvent(o.id, "DirectInvoiceCancelled");
        assertThat(cancelled.get("faKind").asString()).isEqualTo("KOR_ZAL");
        assertThat(cancelled.get("coveredByAdvances").asBoolean()).isTrue();
        assertThat(cancelled.get("lines")).isEmpty();
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("1230.00");
        assertThat(credited(id(adv))).isEqualByComparingTo("0.00");
    }

    @Test
    void advanceCorrectionStaysBetweenDeductionsAndOrder() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "615.00").andExpect(status().isCreated()));
        o.wz(o.lines.getFirst().orderLineId(), 4, TODAY).publish();
        issue(o.id, "DIRECT").andExpect(status().isCreated()); // ROZ deducts 492.00 of 615.00
        int fk = sequence("FK");

        correct(id(adv), "{\"reason\":\"Zwrot zaliczki\",\"zeroAll\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_CORRECTABLE"));
        // 1100.00 net is 1353.00 gross: above the order's 1230.00
        correct(id(adv), """
                {"reason":"Podwyższenie","lines":[{"invoiceLineId":"%s","unitPriceNet":"1100.00"}]}"""
                .formatted(lineId(adv, 0))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        correct(id(adv), """
                {"reason":"Stawka","lines":[{"invoiceLineId":"%s","vatCode":"8"}]}"""
                .formatted(lineId(adv, 0))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_VAT_CODE_INVALID"));
        assertThat(sequence("FK")).isEqualTo(fk);

        // down to exactly what the ROZ deducted (400.00 net = 492.00 gross) is fine; nothing is left to deduct
        JsonNode c = body(correct(id(adv), """
                {"reason":"Rozliczenie","lines":[{"invoiceLineId":"%s","unitPriceNet":"400.00"}]}"""
                .formatted(lineId(adv, 0))).andExpect(status().isCreated()));
        assertThat(c.get("gross").asString()).isEqualTo("-123.00");
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("492.00");
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("0.00");
        // a raise up to the order's gross is fine again: 1000.00 net = 1230.00
        correct(id(adv), """
                {"reason":"Dopłata","lines":[{"invoiceLineId":"%s","unitPriceNet":"1000.00"}]}"""
                .formatted(lineId(adv, 0))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.gross").value("738.00"));
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("1230.00");
    }

    @Test
    void rozCorrectionIsKorRoz() throws Exception {
        Order o = order1230().publish();
        advance(o.id, "615.00").andExpect(status().isCreated());
        o.wz(o.lines.getFirst().orderLineId(), 4, TODAY).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");

        JsonNode c = body(correctQty(id(roz), lineId(roz, 0), "2").andExpect(status().isCreated()));

        assertThat(c.get("faKind").asString()).isEqualTo("KOR_ROZ");
        assertThat(c.get("net").asString()).isEqualTo("-200.00"); // the delivered value of the lines
        assertThat(c.get("vat").asString()).isEqualTo("-46.00");
        assertThat(c.get("gross").asString()).isEqualTo("-246.00");
        assertThat(lastEvent(o.id, "DirectInvoiceIssued").get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(-2);
        // the ROZ's deductions stay consumed
        assertThat(invoicing(o.id).get("advancesRemainingGross").asString()).isEqualTo("123.00");
        assertThat(jdbc.queryForObject("SELECT sum(gross) FROM invoice_advances WHERE invoice_id = ?::uuid",
                BigDecimal.class, id(roz))).isEqualByComparingTo("492.00");
    }

    // ------------------------------------------------------------------------------------------ refusals

    @Test
    void reasonRequired422() throws Exception {
        Fv fv = fiveAtTen();
        for (String body : List.of("{\"lines\":[]}", "{\"reason\":\"  \",\"zeroAll\":true}",
                "{\"reason\":\"" + "x".repeat(256) + "\",\"zeroAll\":true}")) { // too long: same code
            correct(id(fv.invoice()), body).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_REASON_REQUIRED"));
        }
        assertThat(sequence("FK")).isZero();
    }

    @Test
    void quantityAboveCurrentStateIs422() throws Exception {
        Fv fv = fiveAtTen();
        String line = lineId(fv.invoice(), 0);
        for (String q : List.of("6", "-1", "abc", "2.0001")) {
            correctQty(id(fv.invoice()), line, q).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_QUANTITY_INVALID"));
        }
        correctQty(id(fv.invoice()), line, "3").andExpect(status().isCreated());
        // the current state is now 3
        correctQty(id(fv.invoice()), line, "4").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_QUANTITY_INVALID"));
        correct(id(fv.invoice()), """
                {"reason":"x","lines":[{"invoiceLineId":"%s","vatCode":"7"}]}""".formatted(line))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_VAT_CODE_INVALID"));
        correct(id(fv.invoice()), """
                {"reason":"x","lines":[{"invoiceLineId":"%s","unitPriceNet":"-1"}]}""".formatted(line))
                .andExpect(status().isBadRequest());
        assertThat(sequence("FK")).isEqualTo(1);
    }

    @Test
    void noChangeIs422() throws Exception {
        Fv fv = fiveAtTen();
        String line = lineId(fv.invoice(), 0);
        correctQty(id(fv.invoice()), line, "5").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
        correct(id(fv.invoice()), "{\"reason\":\"x\",\"lines\":[]}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
        correct(id(fv.invoice()), """
                {"reason":"x","lines":[{"invoiceLineId":"%s","unitPriceNet":"10.00","vatCode":"23"}]}"""
                .formatted(line)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
        correct(id(fv.invoice()), "{\"reason\":\"Zwrot\",\"zeroAll\":true}").andExpect(status().isCreated());
        // everything is at zero already
        correct(id(fv.invoice()), "{\"reason\":\"Zwrot\",\"zeroAll\":true}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
        assertThat(sequence("FK")).isEqualTo(1);
    }

    @Test
    void unknownLineIs422() throws Exception {
        Fv fv = fiveAtTen();
        String line = lineId(fv.invoice(), 0);
        correctQty(id(fv.invoice()), UUID.randomUUID().toString(), "1").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_LINE_UNKNOWN"));
        correct(id(fv.invoice()), """
                {"reason":"x","lines":[{"invoiceLineId":"%s","quantity":"4"},{"invoiceLineId":"%s","quantity":"3"}]}"""
                .formatted(line, line)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_LINE_UNKNOWN"));
        correct(id(fv.invoice()), "{\"reason\":\"x\",\"lines\":[{\"quantity\":\"1\"}]}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_LINE_UNKNOWN"));
        // a line of another invoice
        Fv other = fiveAtTen();
        correctQty(id(fv.invoice()), lineId(other.invoice(), 0), "1").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_LINE_UNKNOWN"));
        assertThat(sequence("FK")).isZero();
    }

    @Test
    void correctingProformaOrACorrectionIs409() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 5, 5, "10.0000", "50.00", "23");
        o.publish();
        JsonNode proforma = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));
        correct(id(proforma), "{\"reason\":\"x\",\"zeroAll\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_CORRECTABLE"));
        assertThat(proforma.get("actions").get("canCorrect").asBoolean()).isFalse();

        o.wz(l, 5, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        JsonNode c = body(correctQty(id(fv), lineId(fv, 0), "4").andExpect(status().isCreated()));
        correct(id(c), "{\"reason\":\"x\",\"zeroAll\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_CORRECTABLE"));

        Fv cancelled = fiveAtTen();
        cancel(id(cancelled.invoice())).andExpect(status().isOk());
        correct(id(cancelled.invoice()), "{\"reason\":\"x\",\"zeroAll\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_CORRECTABLE"));

        Fv rejected = fiveAtTen();
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED' WHERE id = ?::uuid", id(rejected.invoice()));
        correct(id(rejected.invoice()), "{\"reason\":\"x\",\"zeroAll\":true}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOT_CORRECTABLE"));
        assertThat(sequence("FK")).isEqualTo(1);

        // another company's invoice does not exist for this one
        mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(fv)), UUID.randomUUID(), "COMPANY_ADMIN")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\",\"zeroAll\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void correctingWhileKsefPendingIs409InProgress() throws Exception {
        Fv fv = fiveAtTen();
        for (String ksef : List.of("PENDING", "SENT")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, id(fv.invoice()));
            correctQty(id(fv.invoice()), lineId(fv.invoice(), 0), "4").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
            assertThat(body(read(id(fv.invoice()))).get("actions").get("canCorrect").asBoolean()).isFalse();
        }
        assertThat(sequence("FK")).isZero();

        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", id(fv.invoice()));
        assertThat(body(read(id(fv.invoice()))).get("actions").get("canCorrect").asBoolean()).isTrue();
        correctQty(id(fv.invoice()), lineId(fv.invoice(), 0), "4").andExpect(status().isCreated());
    }

    /**
     * Review F2: a new correction is built on the state after the earlier ones, so it waits while an earlier live one
     * is PENDING/SENT in KSeF and is refused while KSeF rejected one; the rejected one stays retryable and cancellable.
     */
    @Test
    void newCorrectionWaitsForTheEarlierOneInKsef() throws Exception {
        Fv fv = fiveAtTen();
        String inv = id(fv.invoice());
        String line = lineId(fv.invoice(), 0);
        JsonNode k1 = body(correctQty(inv, line, "3").andExpect(status().isCreated()));

        for (String ksef : List.of("PENDING", "SENT")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, id(k1));
            correctQty(inv, line, "2").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"))
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(k1.get("number")
                            .asString())));
            assertThat(body(read(inv)).get("actions").get("canCorrect").asBoolean()).isFalse();
        }
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED', ksef_error_code = 'KSEF_450' WHERE id = ?::uuid",
                id(k1));
        correctQty(inv, line, "2").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        assertThat(body(read(inv)).get("actions").get("canCorrect").asBoolean()).isFalse();
        assertThat(sequence("FK")).isEqualTo(1);

        // the rejected latest correction can be sent again or cancelled
        JsonNode rejected = body(read(id(k1)));
        assertThat(rejected.get("actions").get("canRetryKsef").asBoolean()).isTrue();
        assertThat(rejected.get("actions").get("canCancel").asBoolean()).isTrue();
        cancel(id(k1)).andExpect(status().isOk());

        assertThat(body(read(inv)).get("actions").get("canCorrect").asBoolean()).isTrue();
        JsonNode k2 = body(correctQty(inv, line, "2").andExpect(status().isCreated()));
        assertThat(k2.get("lines").get(0).get("beforeQuantity").asString()).isEqualTo("5"); // k1 is gone
        // an accepted earlier correction is a base to build on
        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", id(k2));
        correctQty(inv, line, "1").andExpect(status().isCreated());
    }

    /** Review F2 for an advance: a KOR_ZAL waits for the earlier KOR_ZAL in KSeF the same way. */
    @Test
    void newAdvanceCorrectionWaitsForTheEarlierOneInKsef() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "615.00").andExpect(status().isCreated()));
        String lower = """
                {"reason":"Obniżenie","lines":[{"invoiceLineId":"%s","unitPriceNet":"%s"}]}""";
        JsonNode k1 = body(correct(id(adv), lower.formatted(lineId(adv, 0), "400.0000"))
                .andExpect(status().isCreated()));
        assertThat(k1.get("faKind").asString()).isEqualTo("KOR_ZAL");

        jdbc.update("UPDATE invoices SET ksef_status = 'PENDING' WHERE id = ?::uuid", id(k1));
        correct(id(adv), lower.formatted(lineId(adv, 0), "300.0000")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_IN_PROGRESS"));
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED', ksef_error_code = 'KSEF_450' WHERE id = ?::uuid",
                id(k1));
        correct(id(adv), lower.formatted(lineId(adv, 0), "300.0000")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_KSEF_UNRESOLVED"));
        assertThat(sequence("FK")).isEqualTo(1);
        // the rejected KOR_ZAL still counts in the ledger until it is cancelled
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("492.00");

        cancel(id(k1)).andExpect(status().isOk());
        assertThat(invoicing(o.id).get("advancesGross").asString()).isEqualTo("615.00");
        assertThat(lastEvent(o.id, "DirectInvoiceCancelled").get("coveredByAdvances").asBoolean()).isFalse();
        correct(id(adv), lower.formatted(lineId(adv, 0), "300.0000")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.gross").value("-246.00"));
    }

    /** A KOR_ZAL that raises an advance may not take it above what is still to be invoiced on the order. */
    @Test
    void advanceCorrectionRaiseIsCappedByWhatIsLeftToInvoice() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "246.00").andExpect(status().isCreated()));
        o.wz(o.lines.getFirst().orderLineId(), 6, TODAY).publish();
        // ROZ of 738.00: 246.00 from the advance, 492.00 due → 1230.00 − 492.00 − 246.00 = 492.00 left
        issue(o.id, "DIRECT").andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("492.00"));
        String raise = """
                {"reason":"Dopłata","lines":[{"invoiceLineId":"%s","unitPriceNet":"%s"}]}""";
        // 600.00 net = 738.00 gross: +492.01 would be needed for 738.01, +492.00 is the most
        correct(id(adv), raise.formatted(lineId(adv, 0), "600.0100")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_EXCEEDS_ORDER"));
        correct(id(adv), raise.formatted(lineId(adv, 0), "600.0000")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.gross").value("492.00"));
    }

    // ------------------------------------------------------------------------------------------ cancel

    @Test
    void cancellingACorrectionRestoresTheOriginalState() throws Exception {
        Fv fv = fiveAtTen();
        String inv = id(fv.invoice());
        String line = lineId(fv.invoice(), 0);
        JsonNode c1 = body(correctQty(inv, line, "3").andExpect(status().isCreated()));
        JsonNode c2 = body(correctQty(inv, line, "1").andExpect(status().isCreated()));
        assertThat(invoicedBase(fv.order().id, fv.orderLine())).isEqualTo(1);
        assertThat(credited(inv)).isEqualByComparingTo("49.20"); // 24.60 + 24.60

        // the original has live corrections; only the latest correction can go
        cancel(inv).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"));
        cancel(id(c1)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVOICE_CANCEL_NOT_ALLOWED"));
        assertThat(body(read(id(c1))).get("actions").get("canCancel").asBoolean()).isFalse();

        cancel(id(c2)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        JsonNode event = lastEvent(fv.order().id, "DirectInvoiceCancelled");
        assertThat(event.get("kind").asString()).isEqualTo("DIRECT_CORRECTION");
        assertThat(event.get("faKind").asString()).isEqualTo("KOR");
        assertThat(event.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(2);
        assertThat(invoicedBase(fv.order().id, fv.orderLine())).isEqualTo(3);
        assertThat(credited(inv)).isEqualByComparingTo("24.60");
        // a cancelled correction still shows its own deltas
        assertThat(body(read(id(c2))).get("totals").get(0).get("net").asString()).isEqualTo("-20.00");

        // the next correction starts from the state after c1
        JsonNode c3 = body(correctQty(inv, line, "2").andExpect(status().isCreated()));
        assertThat(c3.get("lines").get(0).get("beforeQuantity").asString()).isEqualTo("3");
        assertThat(c3.get("net").asString()).isEqualTo("-10.00");
        cancel(id(c3)).andExpect(status().isOk());

        cancel(id(c1)).andExpect(status().isOk());
        assertThat(lastEvent(fv.order().id, "DirectInvoiceCancelled").get("lines").get(0).get("baseQuantity").asInt())
                .isEqualTo(2);
        assertThat(invoicedBase(fv.order().id, fv.orderLine())).isEqualTo(5);
        assertThat(credited(inv)).isEqualByComparingTo("0.00");

        // with every correction cancelled the original can go
        cancel(inv).andExpect(status().isOk());
        assertThat(invoicedBase(fv.order().id, fv.orderLine())).isZero();
    }

    // ------------------------------------------------------------------------------------------ proposal

    /**
     * Review Focus 1: 10 pcs × 100.00; WZ 6 → FV1 (6), WZ 4 → FV2 (4); storno of the second WZ. A new invoice is
     * refused, the proposal reduces the latest invoice FV2 to 0 and leaves FV1 at 6; after that correction 6 are
     * invoiced and the event moves −4.
     */
    @Test
    void twoPartialInvoicesThenWzStornoProposeCorrectingTheLatest() throws Exception {
        Order o = order1230();
        UUID line = o.lines.getFirst().orderLineId();
        o.wz(line, 6, TODAY).publish();
        JsonNode fv1 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        o.wz(line, 4, TODAY).publish();
        JsonNode fv2 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(fv1.get("net").asString()).isEqualTo("600.00");
        assertThat(fv2.get("net").asString()).isEqualTo("400.00");
        assertThat(invoicedBase(o.id, line)).isEqualTo(10);

        o.stornoLast().publish(); // issued 6, invoiced 10

        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOTHING_TO_INVOICE"));

        JsonNode p2 = body(proposal(id(fv2)).andExpect(status().isOk()));
        assertThat(p2.get("invoiceId").asString()).isEqualTo(id(fv2));
        assertThat(p2.get("changed").asBoolean()).isTrue();
        assertThat(p2.get("lines")).singleElement().satisfies(l -> {
            assertThat(l.get("invoiceLineId").asString()).isEqualTo(lineId(fv2, 0));
            assertThat(l.get("salesOrderLineId").asString()).isEqualTo(line.toString());
            assertThat(l.get("currentQuantity").asString()).isEqualTo("4");
            assertThat(l.get("proposedQuantity").asString()).isEqualTo("0");
            assertThat(l.get("unit").asString()).isEqualTo("szt.");
        });
        JsonNode p1 = body(proposal(id(fv1)).andExpect(status().isOk()));
        assertThat(p1.get("changed").asBoolean()).isFalse();
        assertThat(p1.get("lines").get(0).get("currentQuantity").asString()).isEqualTo("6");
        assertThat(p1.get("lines").get(0).get("proposedQuantity").asString()).isEqualTo("6");

        JsonNode c = body(correctQty(id(fv2), lineId(fv2, 0), "0").andExpect(status().isCreated()));

        assertThat(c.get("net").asString()).isEqualTo("-400.00");
        assertThat(c.get("vat").asString()).isEqualTo("-92.00");
        assertThat(c.get("gross").asString()).isEqualTo("-492.00");
        assertThat(invoicedBase(o.id, line)).isEqualTo(6);
        assertThat(lastEvent(o.id, "DirectInvoiceIssued").get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(-4);
        assertThat(body(proposal(id(fv2))).get("changed").asBoolean()).isFalse();
        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOTHING_TO_INVOICE"));
    }

    /**
     * WS-3 Task 12 (C): the latest invoice FV2 is still with KSeF (PENDING), so it cannot be corrected now; its share
     * of the excess is not pushed onto the older FV1 — FV1's proposal stays unchanged.
     */
    @Test
    void proposalSkipsAnInvoiceThatCannotBeCorrectedAndDoesNotPassItsExcessOn() throws Exception {
        Order o = order1230();
        UUID line = o.lines.getFirst().orderLineId();
        o.wz(line, 6, TODAY).publish();
        JsonNode fv1 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        o.wz(line, 4, TODAY).publish();
        JsonNode fv2 = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        o.stornoLast().publish(); // issued 6, invoiced 10: FV2's 4 are the excess

        for (String ksef : List.of("PENDING", "SENT", "REJECTED")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, id(fv2));
            JsonNode p1 = body(proposal(id(fv1)).andExpect(status().isOk()));
            assertThat(p1.get("changed").asBoolean()).as(ksef).isFalse();
            assertThat(p1.get("lines").get(0).get("proposedQuantity").asString()).isEqualTo("6");
        }
        // once FV2 can be corrected again it takes its own excess, FV1 still unchanged
        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", id(fv2));
        assertThat(body(proposal(id(fv2))).get("lines").get(0).get("proposedQuantity").asString()).isEqualTo("0");
        assertThat(body(proposal(id(fv1))).get("changed").asBoolean()).isFalse();
    }

    @Test
    void proposalOfAnythingButALiveDirectInvoiceIsUnchanged() throws Exception {
        Order o = order1230().publish();
        JsonNode adv = body(advance(o.id, "100.00").andExpect(status().isCreated()));
        JsonNode p = body(proposal(id(adv)).andExpect(status().isOk()));
        assertThat(p.get("changed").asBoolean()).isFalse();
        assertThat(p.get("lines")).isEmpty();
    }

    @Test
    void proposalWithInventoryDownIs503() throws Exception {
        Fv fv = fiveAtTen();
        doThrow(unavailable()).when(inventory).fetch(seller, fv.order().id);

        proposal(id(fv.invoice())).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void warehouseSupervisorCannotCorrectOrPropose() throws Exception {
        Fv fv = fiveAtTen();
        mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", id(fv.invoice())), seller, "WAREHOUSE_SUPERVISOR")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\",\"zeroAll\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get(BASE + "/direct-invoices/{id}/correction-proposal", id(fv.invoice())), seller,
                "WAREHOUSE_SUPERVISOR")).andExpect(status().isForbidden());
        assertThat(body(mvc.perform(as(get(BASE + "/direct-invoices/{id}", id(fv.invoice())), seller,
                "WAREHOUSE_SUPERVISOR"))).get("actions").get("canCorrect").asBoolean()).isFalse();
    }

    // ------------------------------------------------------------------------------------------ fix round 1

    @Test
    void twoSequentialPartialZeroingsReturnExactlyTheOriginalVat() throws Exception {
        Order o = new Order();
        UUID a = o.line("A", "szt.", 1, 1, "10.0200", "10.02", "23");
        UUID b = o.line("B", "szt.", 1, 1, "10.0200", "10.02", "23");
        o.wz(a, 1, TODAY).wz(b, 1, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(fv.get("vat").asString()).isEqualTo("4.61");
        assertThat(fv.get("gross").asString()).isEqualTo("24.65");

        JsonNode c1 = body(correctQty(id(fv), lineId(fv, 0), "0").andExpect(status().isCreated()));
        assertThat(c1.get("vat").asString()).isEqualTo("-2.31"); // 2.30 − 4.61
        assertThat(c1.get("totals").get(0).get("vat").asString()).isEqualTo("-2.31");
        JsonNode c2 = body(correct(id(fv), "{\"reason\":\"Zwrot\",\"zeroAll\":true}").andExpect(status().isCreated()));
        assertThat(c2.get("lines")).hasSize(1);
        assertThat(c2.get("vat").asString()).isEqualTo("-2.30");

        assertThat(credited(id(fv))).isEqualByComparingTo(fv.get("gross").asString());
        for (String f : List.of("net", "vat", "gross")) {
            assertThat(new BigDecimal(c1.get(f).asString()).add(new BigDecimal(c2.get(f).asString())))
                    .as(f).isEqualByComparingTo(new BigDecimal(fv.get(f).asString()).negate());
        }
        // the view recomputes the same deltas
        assertThat(body(read(id(c1))).get("totals").get(0).get("vat").asString()).isEqualTo("-2.31");
    }

    @Test
    void requestDecimalsAreBoundedAsText() throws Exception {
        Fv fv = fiveAtTen();
        String inv = id(fv.invoice());
        String line = lineId(fv.invoice(), 0);
        for (String price : List.of("1e999999999", "1e12", "+5", "-5", "100000000000", "1.00001", " ")) {
            correct(inv, """
                    {"reason":"x","lines":[{"invoiceLineId":"%s","unitPriceNet":"%s"}]}""".formatted(line, price))
                    .andExpect(status().isBadRequest());
        }
        for (String q : List.of("0E-999999999", "1e999999999", "+1", "-1", "1e0", " ")) {
            correctQty(inv, line, q).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_QUANTITY_INVALID"));
        }
        assertThat(sequence("FK")).isZero();
        correctQty(inv, line, " 3 ").andExpect(status().isCreated());

        Order o = order1230().publish();
        for (String amount : List.of("1e999999999", "0E-999999999", "+100.00", "-5", "1.001", "10000000000000")) {
            advance(o.id, amount).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_AMOUNT_INVALID"));
        }
        assertThat(sequence("FZ")).isZero();
        advance(o.id, " 100.00 ").andExpect(status().isCreated()).andExpect(jsonPath("$.gross").value("100.00"));
    }

    @Test
    void correctedAmountsAboveTheColumnAre422() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 200, 200, "1.0000", "200.00", "23");
        o.wz(l, 200, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        // 200 × 99 999 999 999.00 = 19 999 999 999 800.00 > 9 999 999 999 999.99
        correct(id(fv), """
                {"reason":"x","lines":[{"invoiceLineId":"%s","unitPriceNet":"99999999999"}]}""".formatted(lineId(fv, 0)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_QUANTITY_INVALID"));
        assertThat(sequence("FK")).isZero();
    }

    @Test
    void reasonTooLongSaysSo() throws Exception {
        Fv fv = fiveAtTen();
        correct(id(fv.invoice()), "{\"reason\":\"" + "x".repeat(256) + "\",\"zeroAll\":true}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_REASON_REQUIRED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("too long")));
    }

    /** Carton line: 2 cartons = 24 pcs invoiced, 5 pcs stornoed → the proposal takes off a whole carton. */
    @Test
    void cartonProposalIsWholeCartonsAndPostable() throws Exception {
        Order o = new Order();
        UUID cartons = o.line("B", "karton", 5, 60, "120.0000", "600.00", "23"); // 12 pcs a carton
        o.wz(cartons, 19, TODAY).wz(cartons, 5, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(fv.get("lines").get(0).get("quantity").asString()).isEqualTo("2");
        o.stornoLast().publish(); // issued 19, invoiced 24: excess 5

        JsonNode p = body(proposal(id(fv)).andExpect(status().isOk()));
        assertThat(p.get("changed").asBoolean()).isTrue();
        JsonNode pl = p.get("lines").get(0);
        assertThat(pl.get("currentQuantity").asString()).isEqualTo("2");
        assertThat(pl.get("proposedQuantity").asString()).isEqualTo("1");
        assertThat(pl.get("unit").asString()).isEqualTo("karton");

        // the proposal posts as it is
        correctQty(id(fv), pl.get("invoiceLineId").asString(), pl.get("proposedQuantity").asString())
                .andExpect(status().isCreated());
        assertThat(invoicedBase(o.id, cartons)).isEqualTo(12);
        assertThat(body(proposal(id(fv))).get("changed").asBoolean()).isFalse();
    }

    @Test
    void invoiceWithoutSalesOrderIsLockedByItsOwnId() throws Exception {
        UUID inv = DirectInvoiceRows.direct(jdbc, "DIRECT", seller, "FV/" + period() + "/99999", "0.00",
                java.time.Instant.now(), null);
        // no lines: nothing to change, but the request went through the lock and the checks
        correct(inv.toString(), "{\"reason\":\"x\",\"zeroAll\":true}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
    }

    // ------------------------------------------------------------------------------------------ fix round 2

    @Test
    void correctionViewIsTheStoredStateEvenAfterTheChainIsCancelled() throws Exception {
        Fv fv = fiveAtTen();
        String inv = id(fv.invoice());
        String line = lineId(fv.invoice(), 0);
        JsonNode c1 = body(correctQty(inv, line, "3").andExpect(status().isCreated()));
        JsonNode c2 = body(correctQty(inv, line, "1").andExpect(status().isCreated()));
        tools.jackson.databind.node.ObjectNode before = (tools.jackson.databind.node.ObjectNode) body(read(id(c2)));
        assertThat(before.get("totals").get(0).get("net").asString()).isEqualTo("-20.00");

        cancel(id(c2)).andExpect(status().isOk());
        cancel(id(c1)).andExpect(status().isOk());

        tools.jackson.databind.node.ObjectNode after = (tools.jackson.databind.node.ObjectNode) body(read(id(c2)));
        assertThat(after.get("status").asString()).isEqualTo("CANCELLED");
        for (tools.jackson.databind.node.ObjectNode v : List.of(before, after)) {
            v.remove("status");
            v.remove("actions");
        }
        assertThat(after).isEqualTo(before);
        assertThat(after.get("totals")).singleElement().satisfies(t -> {
            assertThat(t.get("net").asString()).isEqualTo("-20.00");
            assertThat(t.get("vat").asString()).isEqualTo("-4.60");
            assertThat(t.get("gross").asString()).isEqualTo("-24.60");
        });
        assertThat(after.get("lines").get(0).get("beforeQuantity").asString()).isEqualTo("3");
    }

    @Test
    void correctionAcrossVatCodesShowsStoredNetsPerCodeAndExactHeader() throws Exception {
        Fv fv = fiveAtTen();
        JsonNode c = body(correct(id(fv.invoice()), """
                {"reason":"Stawka","lines":[{"invoiceLineId":"%s","vatCode":"8"}]}"""
                .formatted(lineId(fv.invoice(), 0))).andExpect(status().isCreated()));

        assertThat(c.get("net").asString()).isEqualTo("0.00");
        assertThat(c.get("vat").asString()).isEqualTo("-7.50"); // −11.50 at 23 %, +4.00 at 8 %
        assertThat(c.get("gross").asString()).isEqualTo("-7.50");
        JsonNode totals = c.get("totals");
        assertThat(totals).hasSize(2);
        assertThat(totals.get(0).get("vatCode").asString()).isEqualTo("23");
        assertThat(totals.get(0).get("net").asString()).isEqualTo("-50.00");
        assertThat(totals.get(0).get("vat").asString()).isEqualTo("-11.50"); // stored per code at issue (V3)
        assertThat(totals.get(0).get("gross").asString()).isEqualTo("-61.50");
        assertThat(totals.get(1).get("vatCode").asString()).isEqualTo("8");
        assertThat(totals.get(1).get("net").asString()).isEqualTo("50.00");
        assertThat(totals.get(1).get("vat").asString()).isEqualTo("4.00");
        assertThat(totals.get(1).get("gross").asString()).isEqualTo("54.00");
    }

    // ------------------------------------------------------------------------------------------ task 8 carry-over

    @Test
    void priceOnlyChangeOfAZeroedLineIsEmptyAndConsumesNoNumber() throws Exception {
        Fv fv = fiveAtTen();
        String line = lineId(fv.invoice(), 0);
        correct(id(fv.invoice()), "{\"reason\":\"Zwrot\",\"zeroAll\":true}").andExpect(status().isCreated());
        assertThat(sequence("FK")).isEqualTo(1);

        correct(id(fv.invoice()), """
                {"reason":"Cena","lines":[{"invoiceLineId":"%s","unitPriceNet":"12.5"}]}""".formatted(line))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));
        correct(id(fv.invoice()), """
                {"reason":"Cena","lines":[{"invoiceLineId":"%s","unitPriceNet":"12.5","vatCode":"8"}]}""".formatted(line))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_CORRECTION_EMPTY"));

        assertThat(sequence("FK")).isEqualTo(1);
        assertThat(body(read(id(fv.invoice()))).get("corrections")).hasSize(1);
    }
}
