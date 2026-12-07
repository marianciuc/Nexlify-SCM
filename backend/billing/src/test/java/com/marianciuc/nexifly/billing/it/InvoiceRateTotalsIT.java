package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Per-rate totals stored at issue (V3 {@code invoice_rate_totals}); WS-3 Task 8, carry-over from Task 7. */
class InvoiceRateTotalsIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    ResultActions correct(String invoiceId, String body) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    ResultActions advance(UUID orderId, String amount) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"%s\",\"paidAt\":\"%s\"}"
                        .formatted(orderId, amount, TODAY)));
    }

    /** vat_code → {net, vat, gross} as stored. */
    Map<String, BigDecimal[]> stored(String invoiceId) {
        Map<String, BigDecimal[]> out = new java.util.TreeMap<>();
        jdbc.queryForList("SELECT vat_code, net, vat, gross FROM invoice_rate_totals WHERE invoice_id = ?::uuid",
                invoiceId).forEach(r -> out.put((String) r.get("vat_code"),
                new BigDecimal[] {(BigDecimal) r.get("net"), (BigDecimal) r.get("vat"), (BigDecimal) r.get("gross")}));
        return out;
    }

    BigDecimal sum(String invoiceId, int column) {
        return stored(invoiceId).values().stream().map(v -> v[column]).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void assertSumsEqualHeader(JsonNode inv) {
        String id = inv.get("id").asString();
        assertThat(sum(id, 0)).isEqualByComparingTo(inv.get("net").asString());
        assertThat(sum(id, 1)).isEqualByComparingTo(inv.get("vat").asString());
        assertThat(sum(id, 2)).isEqualByComparingTo(inv.get("gross").asString());
    }

    Order mixed() {
        Order o = new Order();
        o.line("A", "szt.", 7, 7, "13.3333", "93.33", "23");
        o.line("B", "szt.", 3, 3, "9.9900", "29.97", "8");
        o.line("C", "szt.", 2, 2, "5.0000", "10.00", "ZW");
        return o;
    }

    @Test
    void codeChangeCorrectionStoresBothRatesExactly() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 5, 5, "10.0000", "50.00", "23");
        o.wz(l, 5, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Stawka","lines":[{"invoiceLineId":"%s","vatCode":"8"}]}"""
                .formatted(fv.get("lines").get(0).get("id").asString())).andExpect(status().isCreated()));

        Map<String, BigDecimal[]> rows = stored(c.get("id").asString());
        assertThat(rows).containsOnlyKeys("23", "8");
        assertThat(rows.get("23")).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("-50.00"), new BigDecimal("-11.50"), new BigDecimal("-61.50"));
        assertThat(rows.get("8")).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("50.00"), new BigDecimal("4.00"), new BigDecimal("54.00"));
        JsonNode totals = c.get("totals");
        assertThat(totals).hasSize(2);
        assertThat(totals.get(0).get("vat").asString()).isEqualTo("-11.50");
        assertThat(totals.get(1).get("gross").asString()).isEqualTo("54.00");
        assertSumsEqualHeader(c);
        // the stored rows survive a later read unchanged
        assertThat(body(read(c.get("id").asString())).get("totals")).isEqualTo(totals);
    }

    @Test
    void correctionStoresCodesThatOnlyLoseAmounts() throws Exception {
        Order o = mixed();
        o.lines.forEach(l -> o.wz(l.orderLineId(), l.baseQuantity(), TODAY));
        o.publish();
        putSettings("PRZELEW", "USTAWA", "art. 43").andExpect(status().isOk());
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        JsonNode c = body(correct(fv.get("id").asString(), "{\"reason\":\"Zwrot\",\"zeroAll\":true}")
                .andExpect(status().isCreated()));

        assertThat(stored(c.get("id").asString())).containsOnlyKeys("23", "8", "ZW");
        assertThat(c.get("totals")).hasSize(3);
        assertSumsEqualHeader(c);
        // everything taken back: each rate is the negative of the original's
        Map<String, BigDecimal[]> orig = stored(fv.get("id").asString());
        stored(c.get("id").asString()).forEach((code, v) -> {
            for (int i = 0; i < 3; i++) {
                assertThat(v[i]).isEqualByComparingTo(orig.get(code)[i].negate());
            }
        });
    }

    @Test
    void sumOfRateRowsEqualsHeaderForProformaAdvanceVatAndCorrection() throws Exception {
        putSettings("PRZELEW", "USTAWA", "art. 43").andExpect(status().isOk());
        Order o = mixed();
        o.status = "DRAFT";
        o.publish();
        JsonNode pro = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));
        assertThat(stored(pro.get("id").asString())).containsOnlyKeys("23", "8", "ZW");
        assertSumsEqualHeader(pro);

        o.status = "CONFIRMED";
        o.publish();
        JsonNode zal = body(advance(o.id, "100.00").andExpect(status().isCreated()));
        assertThat(stored(zal.get("id").asString())).isNotEmpty();
        assertSumsEqualHeader(zal);
        // the advance part per rate equals the advance's own line
        for (JsonNode line : zal.get("lines")) {
            BigDecimal[] row = stored(zal.get("id").asString()).get(line.get("vatCode").asString());
            assertThat(row[2]).isEqualByComparingTo(line.get("gross").asString());
            assertThat(row[1]).isEqualByComparingTo(line.get("vat").asString());
        }
    }

    @Test
    void vatInvoiceAndItsCorrectionSumToTheirHeaders() throws Exception {
        putSettings("PRZELEW", "USTAWA", "art. 43").andExpect(status().isOk());
        Order o = mixed();
        o.lines.forEach(l -> o.wz(l.orderLineId(), l.baseQuantity(), TODAY));
        o.publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(fv.get("faKind").asString()).isEqualTo("VAT");
        assertSumsEqualHeader(fv);

        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"3"},{"invoiceLineId":"%s","quantity":"1"}]}"""
                .formatted(fv.get("lines").get(0).get("id").asString(), fv.get("lines").get(1).get("id").asString()))
                .andExpect(status().isCreated()));
        assertSumsEqualHeader(c);
        // a second correction telescopes: the rows of both add up to the original minus what is left
        JsonNode c2 = body(correct(fv.get("id").asString(), "{\"reason\":\"Reszta\",\"zeroAll\":true}")
                .andExpect(status().isCreated()));
        assertSumsEqualHeader(c2);
        BigDecimal total = BigDecimal.ZERO;
        for (JsonNode inv : List.of(fv, c, c2)) {
            total = total.add(sum(inv.get("id").asString(), 2));
        }
        assertThat(total).isEqualByComparingTo("0.00");
    }

    @Test
    void rozStoresTheFullDeliveredValueAndSumMinusDeductionsIsTheHeader() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "100.0000", "1000.00", "23");
        o.publish();
        advance(o.id, "615.00").andExpect(status().isCreated());
        o.wz(l, 4, TODAY).publish();

        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(roz.get("faKind").asString()).isEqualTo("ROZ");
        assertThat(roz.get("gross").asString()).isEqualTo("0.00"); // 492.00 delivered, 492.00 of the advance deducted
        Map<String, BigDecimal[]> rows = stored(roz.get("id").asString());
        assertThat(rows).containsOnlyKeys("23");
        assertThat(rows.get("23")[0]).isEqualByComparingTo("400.00");
        assertThat(rows.get("23")[1]).isEqualByComparingTo("92.00");
        assertThat(rows.get("23")[2]).isEqualByComparingTo("492.00");
        BigDecimal deducted = jdbc.queryForObject("SELECT sum(gross) FROM invoice_advances WHERE invoice_id = ?::uuid",
                BigDecimal.class, roz.get("id").asString());
        BigDecimal deductedNet = jdbc.queryForObject("SELECT sum(net) FROM invoice_advances WHERE invoice_id = ?::uuid",
                BigDecimal.class, roz.get("id").asString());
        BigDecimal deductedVat = jdbc.queryForObject("SELECT sum(vat) FROM invoice_advances WHERE invoice_id = ?::uuid",
                BigDecimal.class, roz.get("id").asString());
        assertThat(sum(roz.get("id").asString(), 2).subtract(deducted)).isEqualByComparingTo(roz.get("gross").asString());
        assertThat(sum(roz.get("id").asString(), 0).subtract(deductedNet)).isEqualByComparingTo(roz.get("net").asString());
        assertThat(sum(roz.get("id").asString(), 1).subtract(deductedVat)).isEqualByComparingTo(roz.get("vat").asString());
    }

    @Test
    void invoicesWithoutStoredRowsKeepTheirOldView() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 5, 5, "10.0000", "50.00", "23");
        o.wz(l, 5, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Stawka","lines":[{"invoiceLineId":"%s","vatCode":"8"}]}"""
                .formatted(fv.get("lines").get(0).get("id").asString())).andExpect(status().isCreated()));
        // an invoice issued before V3 has no rows
        jdbc.update("DELETE FROM invoice_rate_totals WHERE invoice_id = ?::uuid", c.get("id").asString());

        JsonNode view = body(read(c.get("id").asString()));

        assertThat(view.get("totals")).hasSize(2);
        assertThat(view.get("totals").get(0).get("net").asString()).isEqualTo("-50.00");
        assertThat(view.get("totals").get(0).get("vat").isNull()).isTrue();
        assertThat(view.get("totals").get(1).get("gross").isNull()).isTrue();
        assertThat(view.get("net").asString()).isEqualTo("0.00");
    }
}
