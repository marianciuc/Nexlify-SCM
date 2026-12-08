package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * Rozrachunki on a real PostgreSQL (spec §5.11, §14.1, §14.2, V9): balances (M6), open items, aging, exceptions, the
 * interest estimate, CSV, the finance audit list and the bounds of every parameter.
 */
@Tag("integration")
class SettlementReportIT extends SettlementItBase {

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

    private JsonNode getOk(String path) throws Exception {
        return body(send(get(BASE + path), null, FINANCE).andExpect(status().isOk()));
    }

    private ResultActions getAs(String path, String roles) throws Exception {
        return send(get(BASE + path), null, roles);
    }

    private JsonNode balances(String query) throws Exception {
        return getOk("/settlements/counterparties" + query);
    }

    private static JsonNode rowOf(JsonNode page, UUID counterparty) {
        for (JsonNode r : page.get("content")) {
            if (r.get("counterpartyId").asString().equals(counterparty.toString())) {
                return r;
            }
        }
        return null;
    }

    private JsonNode balanceOf(UUID counterparty) throws Exception {
        JsonNode row = rowOf(balances("?size=100"), counterparty);
        assertThat(row).as("balance row of " + counterparty).isNotNull();
        return row;
    }

    private JsonNode openItems(String query) throws Exception {
        return getOk("/settlements/open-items" + query);
    }

    private static JsonNode itemOf(JsonNode page, String number) {
        for (JsonNode r : page.get("content")) {
            if (r.get("number").asString().equals(number)) {
                return r;
            }
        }
        throw new AssertionError("no open item " + number + " in " + page);
    }

    private JsonNode payment(String paymentId) throws Exception {
        return body(send(get(BASE + "/payment-journal/{id}", paymentId), null, FINANCE).andExpect(status().isOk()));
    }

    /** A bank payment of {@code party} allocated to one sales invoice. */
    private JsonNode payInvoice(UUID party, String invoiceId, String amount) throws Exception {
        Map<String, Object> in = transfer("IN", party, amount, clockDay());
        in.put("allocations", List.of(row("SALES_INVOICE", invoiceId, amount)));
        return paid(in);
    }

    private JsonNode directInvoiceTo(UUID party, int termDays) throws Exception {
        return directInvoice(party, 5, "100.0000", "500.00", termDays, false);
    }

    /** Registers a supplier invoice (net = gross, no VAT) issued {@code issuedDaysAgo} days ago; due 14 days after. */
    private JsonNode purchase(UUID supplier, String number, String gross, int issuedDaysAgo) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("counterpartyId", supplier.toString());
        in.put("number", number);
        in.put("issueDate", clockDay().minusDays(issuedDaysAgo).toString());
        in.put("net", gross);
        in.put("vat", "0.00");
        in.put("gross", gross);
        JsonNode v = body(send(post(BASE + "/purchase-invoices"), in, FINANCE).andExpect(status().isCreated()));
        assertThat(v.get("status").asString()).isEqualTo("REGISTERED");
        return v;
    }

    private JsonNode correctQuantity(JsonNode invoice, String quantity) throws Exception {
        return body(send(post(BASE + "/direct-invoices/{id}/corrections", id(invoice)),
                "{\"reason\":\"Zwrot towaru\",\"lines\":[{\"invoiceLineId\":\"%s\",\"quantity\":\"%s\"}]}"
                        .formatted(invoice.get("lines").get(0).get("id").asString(), quantity), "COMPANY_FINANCE")
                .andExpect(status().isCreated()));
    }

    /** A confirmed order of {@code party}: 10 × {@code unitNet} at 23 %. */
    private Order order(UUID party, String unitNet, String lineNet) {
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(party, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        o.line("A", "szt.", 10, 10, unitNet, lineNet, "23");
        return o.publish();
    }

    /** An advance of {@code amount} the WS-3 way (no payment): paid at {@code paidAt}. */
    private JsonNode zalWithoutPayment(Order o, String amount) throws Exception {
        String json = "{\"salesOrderId\":\"%s\",\"kind\":\"ADVANCE\",\"amountGross\":\"%s\",\"paidAt\":\"%s\"}"
                .formatted(o.id, amount, clockDay());
        return body(send(post(BASE + "/direct-invoices"), json, "SALES_MANAGER").andExpect(status().isCreated()));
    }

    /** CSV of a settlement endpoint as text without the BOM; the BOM itself is asserted by the caller. */
    private MockHttpServletResponse csv(String path) throws Exception {
        MockHttpServletResponse r = send(get(BASE + path), null, FINANCE).andExpect(status().isOk()).andReturn()
                .getResponse();
        assertThat(r.getContentType()).startsWith("text/csv");
        assertThat(r.getHeader("X-Export-Truncated")).isNull();
        return r;
    }

    private static List<String> csvLines(MockHttpServletResponse r) throws Exception {
        byte[] raw = r.getContentAsByteArray();
        assertThat(raw[0]).isEqualTo((byte) 0xEF);
        assertThat(raw[1]).isEqualTo((byte) 0xBB);
        assertThat(raw[2]).isEqualTo((byte) 0xBF);
        String text = new String(raw, 3, raw.length - 3, StandardCharsets.UTF_8);
        assertThat(text).endsWith("\r\n");
        return List.of(text.split("\r\n"));
    }

    // ------------------------------------------------------------------------------------------ balances

    @Test
    void balancesFollowM6() throws Exception {
        // spec 14.1: KP 300 + ZAL 300, ROZ 930, PB 1000 (70 over), KW 70 against the PB → everything settles, net 0.00
        String k1 = cashRegister("K1", today.minusDays(3), "500.00");
        Order o = order(buyer, "100.0000", "1000.00");
        Map<String, Object> zalBody = new LinkedHashMap<>();
        zalBody.put("salesOrderId", o.id.toString());
        zalBody.put("kind", "ADVANCE");
        zalBody.put("amountGross", "300.00");
        zalBody.put("payment", Map.of("method", "CASH", "date", today.toString(), "registerId", k1));
        body(send(post(BASE + "/direct-invoices"), zalBody, "SALES_MANAGER").andExpect(status().isCreated()));
        o.wz(o.lines.getFirst().orderLineId(), 10, today).publish();
        JsonNode roz = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(roz.get("payable").asString()).isEqualTo("930.00");
        JsonNode midway = balanceOf(buyer);
        assertThat(midway.get("receivableOpen").asString()).isEqualTo("930.00");
        assertThat(midway.get("net").asString()).isEqualTo("930.00");
        Map<String, Object> bank = transfer("IN", buyer, "1000.00", today);
        bank.put("autoAllocate", true);
        JsonNode pb = paid(bank);
        assertThat(balanceOf(buyer).get("net").asString()).isEqualTo("-70.00");
        clock.advance(Duration.ofSeconds(1));
        Map<String, Object> kw = cash("OUT", k1, "70.00", today);
        kw.put("purpose", "COUNTERPARTY");
        kw.put("counterpartyId", buyer.toString());
        kw.remove("description");
        kw.put("allocations", List.of(row("PAYMENT", id(pb), "70.00")));
        paid(kw);
        JsonNode first = balanceOf(buyer);
        assertThat(first.get("net").asString()).isEqualTo("0.00");
        assertThat(first.get("receivableOpen").asString()).isEqualTo("0.00");
        assertThat(first.get("receivableOverdue").asString()).isEqualTo("0.00");
        assertThat(first.get("payableOpen").asString()).isEqualTo("0.00");
        assertThat(first.get("unallocatedIn").asString()).isEqualTo("0.00");
        assertThat(first.get("unallocatedOut").asString()).isEqualTo("0.00");
        assertThat(first.get("oldestOverdueDays").isNull()).isTrue();
        assertThat(first.get("lastPaymentDate").asString()).isEqualTo(today.toString());

        // spec 14.2: FV 615 paid 400 + 215, then a return of 2 pieces (−246): the 246 left on the payments is owed back
        UUID second = counterparty("Piekarnia Wschód sp. j.", "9512345675", true, false);
        JsonNode fv = fv615(second);
        payInvoice(second, id(fv), "400.00");
        clock.advance(Duration.ofDays(2));
        payInvoice(second, id(fv), "215.00");
        clock.advance(Duration.ofHours(1));
        correctQuantity(fv, "3");
        JsonNode row = balanceOf(second);
        assertThat(row.get("net").asString()).isEqualTo("-246.00");
        assertThat(row.get("unallocatedIn").asString()).isEqualTo("246.00");
        assertThat(row.get("receivableOpen").asString()).isEqualTo("0.00");
        assertThat(row.get("name").asString()).isEqualTo("Piekarnia Wschód sp. j.");
        assertThat(row.get("nip").asString()).isEqualTo("9512345675");

        // a supplier: payable 1230.00 reduces the net, an OUT payment left unallocated raises it
        UUID supplier = counterparty("Hurtownia Pasz sp. z o.o.", "5260250995", false, true);
        purchase(supplier, "FV/9/2026", "1230.00", 1);
        JsonNode sup = balanceOf(supplier);
        assertThat(sup.get("payableOpen").asString()).isEqualTo("1230.00");
        assertThat(sup.get("net").asString()).isEqualTo("-1230.00");
        paid(transfer("OUT", supplier, "100.00", clockDay()));
        JsonNode supAfter = balanceOf(supplier);
        assertThat(supAfter.get("unallocatedOut").asString()).isEqualTo("100.00");
        assertThat(supAfter.get("net").asString()).isEqualTo("-1130.00");
    }

    @Test
    void onlyCounterpartiesWithItemsOrPayments() throws Exception {
        UUID withInvoice = buyer;
        directInvoiceTo(withInvoice, 14);
        UUID withPayment = counterparty("Kowalski i Syn sp. z o.o.", "5252344078", true, false);
        paid(transfer("IN", withPayment, "100.00", clockDay()));
        UUID onlyCancelledPayment = counterparty("Anulowana Firma sp. z o.o.", "7740001454", true, false);
        JsonNode cancelled = paid(transfer("IN", onlyCancelledPayment, "50.00", clockDay()));
        cancelPayment(id(cancelled), "pomyłka").andExpect(status().isOk());
        counterparty("Bez dokumentów sp. z o.o.", "1132191023", true, false); // known to inventory, nothing here
        // a cash document without a counterparty is not part of any balance
        String k1 = cashRegister("K1", today.minusDays(2), "0.00");
        paid(cash("IN", k1, "10.00", today.minusDays(1)));

        JsonNode page = balances("?size=100");
        assertThat(page.get("totalElements").asInt()).isEqualTo(2);
        assertThat(rowOf(page, withInvoice)).isNotNull();
        assertThat(rowOf(page, onlyCancelledPayment)).isNull();
        // name: from the snapshot a payment created, else the latest document
        assertThat(rowOf(page, withInvoice).get("name").asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(rowOf(page, withPayment).get("name").asString()).isEqualTo("Kowalski i Syn sp. z o.o.");
        assertThat(rowOf(page, withPayment).get("unallocatedIn").asString()).isEqualTo("100.00");
        assertThat(rowOf(page, withPayment).get("net").asString()).isEqualTo("-100.00");
        // sorted by name; the search finds by name part and by NIP
        assertThat(page.get("content").get(0).get("name").asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(balances("?q=kowalski").get("totalElements").asInt()).isEqualTo(1);
        assertThat(balances("?q=5252344078").get("totalElements").asInt()).isEqualTo(1);
        assertThat(balances("?q=nic-takiego").get("totalElements").asInt()).isZero();
    }

    @Test
    void overdueOnlyAndSideFilters() throws Exception {
        UUID late = counterparty("Spóźnialski sp. z o.o.", "8992764573", true, false);
        UUID punctual = counterparty("Terminowy sp. z o.o.", "6762357548", true, false);
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        directInvoiceTo(late, 1);
        directInvoiceTo(punctual, 30);
        today(today.plusDays(10));
        purchase(supplier, "FV/S/1", "500.00", 40); // due 14 days after issue → 26 days overdue
        // a party that has only a payable and nothing due yet
        UUID oweOnly = counterparty("Wierzyciel Tylko sp. z o.o.", "9512345675", false, true);
        purchase(oweOnly, "FV/S/2", "200.00", 1); // not due yet

        assertThat(balances("?size=100").get("totalElements").asInt()).isEqualTo(4);
        assertThat(balanceOf(late).get("oldestOverdueDays").asInt()).isEqualTo(9);
        assertThat(balanceOf(late).get("receivableOverdue").asString()).isEqualTo("615.00");
        assertThat(balanceOf(punctual).get("receivableOverdue").asString()).isEqualTo("0.00");
        assertThat(balanceOf(supplier).get("payableOverdue").asString()).isEqualTo("500.00");
        assertThat(balanceOf(supplier).get("oldestOverdueDays").asInt()).isEqualTo(26);

        assertThat(ids(balances("?overdueOnly=true"))).containsExactlyInAnyOrder(late.toString(), supplier.toString());
        assertThat(ids(balances("?side=RECEIVABLE"))).containsExactlyInAnyOrder(late.toString(), punctual.toString());
        assertThat(ids(balances("?side=PAYABLE"))).containsExactlyInAnyOrder(supplier.toString(), oweOnly.toString());
        assertThat(ids(balances("?side=RECEIVABLE&overdueOnly=true"))).containsExactly(late.toString());
        assertThat(ids(balances("?side=PAYABLE&overdueOnly=true"))).containsExactly(supplier.toString());
        assertThat(ids(balances("?side=ALL"))).hasSize(4);
    }

    private static List<String> ids(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.get("content").forEach(r -> out.add(r.get("counterpartyId").asString()));
        return out;
    }

    // ------------------------------------------------------------------------------------------ open items and aging

    /** Five invoices of one buyer, due 100, 80, 50, 25 and 5 days after issue, and one due in the future; today = +100. */
    private Map<Integer, String> fiveBuckets() throws Exception {
        Map<Integer, String> numbers = new LinkedHashMap<>();
        for (int term : new int[] {100, 80, 50, 25, 5, 130}) {
            numbers.put(term, directInvoiceTo(buyer, term).get("number").asString());
            clock.advance(Duration.ofSeconds(1));
        }
        today(today.plusDays(100));
        return numbers;
    }

    @Test
    void openItemsBothSidesWithBucketsAndDays() throws Exception {
        Map<Integer, String> n = fiveBuckets();
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        purchase(supplier, "FV/S/1", "500.00", 120); // due 106 days ago... issued 120 days ago, due +14 → 106 days
        purchase(supplier, "FV/S/2", "100.00", 3);

        JsonNode sales = openItems("?side=RECEIVABLE&size=100");
        assertThat(sales.get("totalElements").asInt()).isEqualTo(6);
        // order: due date ascending, so the oldest due first
        assertThat(sales.get("content").get(0).get("number").asString()).isEqualTo(n.get(5));
        JsonNode d95 = itemOf(sales, n.get(5));
        assertThat(d95.get("daysOverdue").asInt()).isEqualTo(95);
        assertThat(d95.get("bucket").asString()).isEqualTo("D90_PLUS");
        assertThat(d95.get("side").asString()).isEqualTo("RECEIVABLE");
        assertThat(d95.get("targetType").asString()).isEqualTo("SALES_INVOICE");
        assertThat(d95.get("kind").asString()).isEqualTo("DIRECT");
        assertThat(d95.get("faKind").asString()).isEqualTo("VAT");
        assertThat(d95.get("counterpartyId").asString()).isEqualTo(buyer.toString());
        assertThat(d95.get("counterpartyName").asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(d95.get("payable").asString()).isEqualTo("615.00");
        assertThat(d95.get("settled").asString()).isEqualTo("0.00");
        assertThat(d95.get("open").asString()).isEqualTo("615.00");
        assertThat(d95.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(d95.get("splitPayment").asBoolean()).isFalse();
        assertThat(d95.get("issueDate").asString()).isEqualTo(today.toString());
        assertThat(d95.get("dueDate").asString()).isEqualTo(today.plusDays(5).toString());
        assertThat(itemOf(sales, n.get(25)).get("daysOverdue").asInt()).isEqualTo(75);
        assertThat(itemOf(sales, n.get(25)).get("bucket").asString()).isEqualTo("D61_90");
        assertThat(itemOf(sales, n.get(50)).get("bucket").asString()).isEqualTo("D31_60");
        assertThat(itemOf(sales, n.get(80)).get("daysOverdue").asInt()).isEqualTo(20);
        assertThat(itemOf(sales, n.get(80)).get("bucket").asString()).isEqualTo("D1_30");
        assertThat(itemOf(sales, n.get(100)).get("daysOverdue").asInt()).isZero(); // due today is on time
        assertThat(itemOf(sales, n.get(100)).get("bucket").asString()).isEqualTo("NOT_DUE");
        assertThat(itemOf(sales, n.get(130)).get("daysOverdue").asInt()).isZero();
        assertThat(itemOf(sales, n.get(130)).get("bucket").asString()).isEqualTo("NOT_DUE");

        JsonNode purchases = openItems("?side=PAYABLE&size=100");
        assertThat(purchases.get("totalElements").asInt()).isEqualTo(2);
        JsonNode old = itemOf(purchases, "FV/S/1");
        assertThat(old.get("targetType").asString()).isEqualTo("PURCHASE_INVOICE");
        assertThat(old.get("kind").asString()).isEqualTo("INVOICE");
        assertThat(old.get("faKind").isNull()).isTrue();
        assertThat(old.get("daysOverdue").asInt()).isEqualTo(106);
        assertThat(old.get("bucket").asString()).isEqualTo("D90_PLUS");
        assertThat(old.get("interestEstimate").isNull()).isTrue(); // purchases never carry interest
        assertThat(itemOf(purchases, "FV/S/2").get("bucket").asString()).isEqualTo("NOT_DUE");

        JsonNode both = openItems("?size=100");
        assertThat(both.get("totalElements").asInt()).isEqualTo(8);
        assertThat(openItems("?side=ALL&size=100").get("totalElements").asInt()).isEqualTo(8);
        assertThat(openItems("?overdueOnly=true&size=100").get("totalElements").asInt()).isEqualTo(5);
        assertThat(openItems("?bucket=D31_60&size=100").get("totalElements").asInt()).isEqualTo(1);
        assertThat(openItems("?bucket=D90_PLUS&size=100").get("totalElements").asInt()).isEqualTo(2);
        assertThat(openItems("?bucket=NOT_DUE&size=100").get("totalElements").asInt()).isEqualTo(3);
        assertThat(openItems("?counterpartyId=" + supplier + "&size=100").get("totalElements").asInt()).isEqualTo(2);
        JsonNode paged = openItems("?size=3&page=2");
        assertThat(paged.get("content").size()).isEqualTo(2);
        assertThat(paged.get("totalElements").asInt()).isEqualTo(8);
        assertThat(paged.get("totalPages").asInt()).isEqualTo(3);
        assertThat(openItems("?size=3&page=9").get("content").size()).isZero();
    }

    @Test
    void agingTotalsEqualOpenItems() throws Exception {
        fiveBuckets();
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        purchase(supplier, "FV/S/1", "500.00", 120);
        purchase(supplier, "FV/S/2", "100.00", 3);
        // a part payment lowers the open amount of one invoice
        JsonNode some = openItems("?side=RECEIVABLE&size=100").get("content").get(0);
        payInvoice(buyer, id(some), "15.00");

        for (String side : List.of("RECEIVABLE", "PAYABLE")) {
            JsonNode aging = getOk("/settlements/aging?side=" + side);
            assertThat(aging.get("side").asString()).isEqualTo(side);
            assertThat(aging.get("asOf").asString()).isEqualTo(today.plusDays(100).toString());
            assertThat(aging.get("buckets").toString())
                    .isEqualTo("[\"NOT_DUE\",\"D1_30\",\"D31_60\",\"D61_90\",\"D90_PLUS\"]");
            Map<String, BigDecimal> expected = new LinkedHashMap<>();
            for (String b : List.of("NOT_DUE", "D1_30", "D31_60", "D61_90", "D90_PLUS")) {
                expected.put(b, BigDecimal.ZERO);
            }
            for (JsonNode item : openItems("?side=" + side + "&size=100").get("content")) {
                expected.merge(item.get("bucket").asString(), new BigDecimal(item.get("open").asString()), BigDecimal::add);
            }
            BigDecimal all = BigDecimal.ZERO;
            for (Map.Entry<String, BigDecimal> e : expected.entrySet()) {
                assertThat(new BigDecimal(aging.get("totals").get(e.getKey()).asString())).as(side + " " + e.getKey())
                        .isEqualByComparingTo(e.getValue());
                all = all.add(e.getValue());
            }
            assertThat(new BigDecimal(aging.get("totals").get("total").asString())).isEqualByComparingTo(all);
            // the rows add up to the totals too
            BigDecimal rows = BigDecimal.ZERO;
            for (JsonNode r : aging.get("rows")) {
                BigDecimal rowTotal = BigDecimal.ZERO;
                for (String b : expected.keySet()) {
                    rowTotal = rowTotal.add(new BigDecimal(r.get("amounts").get(b).asString()));
                }
                assertThat(new BigDecimal(r.get("total").asString())).isEqualByComparingTo(rowTotal);
                rows = rows.add(rowTotal);
            }
            assertThat(rows).isEqualByComparingTo(all);
        }
        // every aging cell equals the sum of the open items of that counterparty and bucket (drill-down)
        for (String side : List.of("RECEIVABLE", "PAYABLE")) {
            for (JsonNode r : getOk("/settlements/aging?side=" + side).get("rows")) {
                for (String b : List.of("NOT_DUE", "D1_30", "D31_60", "D61_90", "D90_PLUS")) {
                    BigDecimal sum = BigDecimal.ZERO;
                    for (JsonNode item : openItems("?side=" + side + "&counterpartyId=" + r.get("counterpartyId").asString()
                            + "&bucket=" + b + "&size=100").get("content")) {
                        sum = sum.add(new BigDecimal(item.get("open").asString()));
                    }
                    assertThat(sum).as(side + " " + b).isEqualByComparingTo(r.get("amounts").get(b).asString());
                }
            }
        }
        JsonNode receivable = getOk("/settlements/aging");
        assertThat(receivable.get("side").asString()).isEqualTo("RECEIVABLE");
        assertThat(receivable.get("totals").get("total").asString()).isEqualTo("3675.00"); // 6 × 615.00 − 15.00
    }

    // ------------------------------------------------------------------------------------------ exceptions

    @Test
    void exceptionsListAllFourTypes() throws Exception {
        // ADVANCE_WITHOUT_PAYMENT: a ZAL issued without a payment
        Order o = order(buyer, "100.0000", "1000.00");
        JsonNode zal = zalWithoutPayment(o, "615.00");
        // UNALLOCATED_PAYMENT + ACKNOWLEDGED_WARNING: a KP above the cash limit, acknowledged, allocated to nothing
        String k1 = cashRegister("K1", today.minusDays(3), "0.00");
        Map<String, Object> kp = cash("IN", k1, "15000.01", today);
        kp.put("purpose", "COUNTERPARTY");
        kp.put("counterpartyId", buyer.toString());
        kp.put("acknowledgedWarnings", List.of("CASH_LIMIT"));
        JsonNode payment = paid(kp);
        // TO_REFUND: a supplier correction larger than the invoice
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        JsonNode inv = purchase(supplier, "FV/R/1", "1230.00", 1);
        body(send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)),
                "{\"number\":\"KFV/R/1\",\"issueDate\":\"%s\",\"net\":\"-1500.00\",\"vat\":\"0.00\",\"gross\":\"-1500.00\",\"reason\":\"Rabat\"}"
                        .formatted(clockDay()), FINANCE).andExpect(status().isCreated()));

        JsonNode page = getOk("/settlements/exceptions?size=100");
        assertThat(page.get("totalElements").asInt()).isEqualTo(4);
        Map<String, JsonNode> byType = new LinkedHashMap<>();
        page.get("content").forEach(r -> byType.put(r.get("type").asString(), r));
        assertThat(byType.keySet()).containsExactlyInAnyOrder("ADVANCE_WITHOUT_PAYMENT", "TO_REFUND",
                "UNALLOCATED_PAYMENT", "ACKNOWLEDGED_WARNING");
        JsonNode advance = byType.get("ADVANCE_WITHOUT_PAYMENT");
        assertThat(advance.get("documentId").asString()).isEqualTo(id(zal));
        assertThat(advance.get("documentNumber").asString()).isEqualTo(zal.get("number").asString());
        assertThat(advance.get("amount").asString()).isEqualTo("615.00");
        assertThat(advance.get("counterpartyId").asString()).isEqualTo(buyer.toString());
        assertThat(advance.get("date").asString()).isEqualTo(today.toString());
        JsonNode refund = byType.get("TO_REFUND");
        assertThat(refund.get("documentId").asString()).isEqualTo(id(inv));
        assertThat(refund.get("amount").asString()).isEqualTo("270.00");
        assertThat(refund.get("counterpartyId").asString()).isEqualTo(supplier.toString());
        assertThat(byType.get("UNALLOCATED_PAYMENT").get("documentId").asString()).isEqualTo(id(payment));
        assertThat(byType.get("UNALLOCATED_PAYMENT").get("amount").asString()).isEqualTo("15000.01");
        assertThat(byType.get("ACKNOWLEDGED_WARNING").get("documentNumber").asString())
                .isEqualTo(payment.get("number").asString());
        assertThat(byType.get("ACKNOWLEDGED_WARNING").get("amount").asString()).isEqualTo("15000.01");
        // a page of one
        JsonNode one = getOk("/settlements/exceptions?size=1&page=3");
        assertThat(one.get("content").size()).isEqualTo(1);
        assertThat(one.get("totalPages").asInt()).isEqualTo(4);

        // the counterparty card shows its own exceptions and lists
        JsonNode card = getOk("/settlements/counterparties/" + buyer);
        assertThat(card.get("exceptions").size()).isEqualTo(3);
        assertThat(card.get("counterparty").get("id").asString()).isEqualTo(buyer.toString());
        assertThat(card.get("counterparty").get("name").asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(card.get("counterparty").get("street").asString()).isEqualTo("ul. Długa 5");
        assertThat(card.get("counterparty").get("city").asString()).isEqualTo("Gdańsk");
        assertThat(card.get("summary").get("counterpartyId").asString()).isEqualTo(buyer.toString());
        assertThat(card.get("summary").get("net").asString()).isEqualTo("-14385.01"); // 615.00 − 15000.01
        assertThat(card.get("receivables").size()).isEqualTo(1);
        assertThat(card.get("receivables").get(0).get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(card.get("payables").size()).isZero();
        assertThat(card.get("unallocatedPayments").size()).isEqualTo(1);
        assertThat(card.get("unallocatedPayments").get(0).get("id").asString()).isEqualTo(id(payment));
        assertThat(card.get("recentPayments").size()).isEqualTo(1);
        assertThat(getOk("/settlements/counterparties/" + supplier).get("payables").size()).isEqualTo(1);
    }

    @Test
    void counterpartyWithoutItemsOrPaymentsIs404() throws Exception {
        UUID known = counterparty("Znana Firma sp. z o.o.", "5252344078", true, false);
        getAs("/settlements/counterparties/" + known, FINANCE).andExpect(status().isNotFound());
        getAs("/settlements/counterparties/" + UUID.randomUUID(), FINANCE).andExpect(status().isNotFound());
        // another company's counterparty with items is 404 for this one
        directInvoiceTo(buyer, 14);
        UUID other = UUID.randomUUID();
        mvc.perform(as(get(BASE + "/settlements/counterparties/" + buyer), other, FINANCE)).andExpect(status().isNotFound());
        getAs("/settlements/counterparties/" + buyer, FINANCE).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------------------------------ interest

    @Test
    void interestEstimateFollowsTheRatesOfEachHalfYear() throws Exception {
        LocalDate issued = LocalDate.of(2026, 3, 10);
        today(issued);
        JsonNode inv = directInvoiceTo(buyer, 1); // due 2026-03-11
        today(LocalDate.of(2026, 4, 9)); // 29 days overdue at 14.00 %: 615.00 × 14 × 29 / 36500 = 6.84
        JsonNode item = itemOf(openItems("?size=100"), inv.get("number").asString());
        assertThat(item.get("daysOverdue").asInt()).isEqualTo(29);
        assertThat(item.get("interestEstimate").asString()).isEqualTo("6.84");
        // not overdue: no interest
        today(LocalDate.of(2026, 3, 11));
        assertThat(itemOf(openItems("?size=100"), inv.get("number").asString()).get("interestEstimate").isNull())
                .isTrue();

        // across the half-year edge: due 06-21 → 9 days at 14.00 % (06-22..06-30), 10 days at 13.75 % (07-01..07-10)
        today(LocalDate.of(2026, 6, 20));
        JsonNode edge = directInvoiceTo(buyer, 1);
        today(LocalDate.of(2026, 7, 10));
        JsonNode e = itemOf(openItems("?size=100"), edge.get("number").asString());
        assertThat(e.get("daysOverdue").asInt()).isEqualTo(19);
        assertThat(e.get("interestEstimate").asString()).isEqualTo("4.44");

        // the half-year after the last verified rate has none: no estimate, never a guess
        today(LocalDate.of(2027, 1, 15));
        assertThat(itemOf(openItems("?size=100"), edge.get("number").asString()).get("interestEstimate").isNull())
                .isTrue();
    }

    @Test
    void interestNullWithoutRates() throws Exception {
        today(LocalDate.of(2026, 3, 10));
        JsonNode inv = directInvoiceTo(buyer, 1);
        today(LocalDate.of(2026, 4, 9));
        // the rows are deleted inside a transaction the request joins and rolled back afterwards: other tests keep V9
        tx.executeWithoutResult(s -> {
            try {
                jdbc.update("DELETE FROM statutory_interest_rates");
                JsonNode page = body(send(get(BASE + "/settlements/open-items?size=100"), null, FINANCE)
                        .andExpect(status().isOk()));
                JsonNode item = itemOf(page, inv.get("number").asString());
                assertThat(item.get("daysOverdue").asInt()).isEqualTo(29);
                assertThat(item.get("interestEstimate").isNull()).isTrue();
                assertThat(item.get("open").asString()).isEqualTo("615.00");
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            } finally {
                s.setRollbackOnly();
            }
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM statutory_interest_rates", Integer.class)).isEqualTo(6);
    }

    @Test
    void ratesOutsideHalfYearStartRejected() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO statutory_interest_rates (valid_from, rate_pct, source) VALUES ('2026-02-01', 10.00, 'x')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO statutory_interest_rates (valid_from, rate_pct, source) VALUES ('2027-01-02', 10.00, 'x')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO statutory_interest_rates (valid_from, rate_pct, source) VALUES ('2027-01-01', 0.00, 'x')"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM statutory_interest_rates", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT rate_pct FROM statutory_interest_rates WHERE valid_from = '2026-07-01'",
                BigDecimal.class)).isEqualByComparingTo("13.75");
    }

    @Test
    void advancesNeverInAgingOrInterest() throws Exception {
        today(LocalDate.of(2026, 3, 10));
        Order o = order(buyer, "100.0000", "1000.00");
        JsonNode zal = zalWithoutPayment(o, "615.00");
        today(LocalDate.of(2026, 6, 10)); // 92 days later
        JsonNode item = itemOf(openItems("?size=100"), zal.get("number").asString());
        assertThat(item.get("kind").asString()).isEqualTo("ADVANCE");
        assertThat(item.get("faKind").asString()).isEqualTo("ZAL");
        assertThat(item.get("open").asString()).isEqualTo("615.00");
        assertThat(item.get("paymentStatus").asString()).isEqualTo("UNPAID");
        assertThat(item.get("daysOverdue").isNull()).isTrue();
        assertThat(item.get("bucket").isNull()).isTrue();
        assertThat(item.get("interestEstimate").isNull()).isTrue();
        assertThat(openItems("?overdueOnly=true").get("totalElements").asInt()).isZero();
        assertThat(openItems("?bucket=D90_PLUS").get("totalElements").asInt()).isZero();
        assertThat(openItems("?bucket=NOT_DUE").get("totalElements").asInt()).isZero();
        JsonNode aging = getOk("/settlements/aging");
        assertThat(aging.get("rows").size()).isZero();
        assertThat(aging.get("totals").get("total").asString()).isEqualTo("0.00");
        JsonNode row = balanceOf(buyer);
        assertThat(row.get("receivableOpen").asString()).isEqualTo("615.00");
        assertThat(row.get("receivableOverdue").asString()).isEqualTo("0.00");
        assertThat(row.get("oldestOverdueDays").isNull()).isTrue();
    }

    // ------------------------------------------------------------------------------------------ CSV

    @Test
    void csvExportsAreSemicolonDotBom() throws Exception {
        UUID semi = counterparty("Firma; \"Cudzysłów\" sp. z o.o.", "5252344078", true, false);
        directInvoiceTo(buyer, 1);
        directInvoiceTo(semi, 14);
        today(today.plusDays(5));
        paid(transfer("IN", semi, "100.50", clockDay()));

        List<String> balances = csvLines(csv("/settlements/counterparties?format=csv"));
        assertThat(balances.getFirst()).isEqualTo("counterpartyId;name;nip;receivableOpen;receivableOverdue;payableOpen;"
                + "payableOverdue;unallocatedIn;unallocatedOut;net;oldestOverdueDays;lastPaymentDate;interestEstimate");
        assertThat(balances).hasSize(3);
        String buyerLine = balances.stream().filter(l -> l.startsWith(buyer.toString())).findFirst().orElseThrow();
        assertThat(buyerLine).contains(";Hurtownia Bałtyk sp. z o.o.;5833012343;615.00;615.00;0.00;0.00;0.00;0.00;615.00;4;");
        String semiLine = balances.stream().filter(l -> l.startsWith(semi.toString())).findFirst().orElseThrow();
        assertThat(semiLine).contains("\"Firma; \"\"Cudzysłów\"\" sp. z o.o.\"").contains(";100.50;").contains(";514.50;");
        assertThat(String.join("", balances)).doesNotContain(",");

        List<String> items = csvLines(csv("/settlements/open-items?format=csv&side=RECEIVABLE"));
        assertThat(items.getFirst()).isEqualTo("side;kind;faKind;number;counterparty;issueDate;dueDate;payable;settled;"
                + "open;paymentStatus;daysOverdue;bucket;interestEstimate;splitPayment");
        assertThat(items).hasSize(3);
        assertThat(items.stream().filter(l -> l.contains(";D1_30;")).findFirst().orElseThrow())
                .startsWith("RECEIVABLE;DIRECT;VAT;").contains(";615.00;0.00;615.00;UNPAID;4;D1_30;").endsWith(";false");

        List<String> aging = csvLines(csv("/settlements/aging?format=csv"));
        assertThat(aging.getFirst()).isEqualTo("counterpartyId;counterparty;NOT_DUE;D1_30;D31_60;D61_90;D90_PLUS;total");
        assertThat(aging).hasSize(4); // two counterparties and the total
        assertThat(aging.getLast()).isEqualTo(";TOTAL;615.00;615.00;0.00;0.00;0.00;1230.00");
        assertThat(csv("/settlements/open-items?format=CSV").getContentType()).startsWith("text/csv");
    }

    @Test
    void csvKeepsNegativeAmountsNumeric() throws Exception {
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        JsonNode inv = purchase(supplier, "FV/R/1", "1230.00", 1);
        body(send(post(BASE + "/purchase-invoices/{id}/corrections", id(inv)),
                "{\"number\":\"KFV/R/1\",\"issueDate\":\"%s\",\"net\":\"-1500.00\",\"vat\":\"0.00\",\"gross\":\"-1500.00\",\"reason\":\"Rabat\"}"
                        .formatted(clockDay()), FINANCE).andExpect(status().isCreated()));
        List<String> items = csvLines(csv("/settlements/open-items?format=csv&side=PAYABLE"));
        assertThat(items.get(1)).contains(";-270.00;0.00;-270.00;TO_REFUND;").doesNotContain("'");
        // payable −270.00 and net = −(−270.00) = 270.00; a customer overpayment gives a negative net
        paid(transfer("IN", buyer, "246.00", clockDay()));
        List<String> balances = csvLines(csv("/settlements/counterparties?format=csv"));
        String line = balances.stream().filter(l -> l.startsWith(buyer.toString())).findFirst().orElseThrow();
        assertThat(line).contains(";246.00;0.00;-246.00;").doesNotContain("'");
    }

    @Test
    void balanceInterestIsTheSumOfItemEstimates() throws Exception {
        today(LocalDate.of(2026, 3, 10));
        JsonNode a = directInvoiceTo(buyer, 1);
        JsonNode b = directInvoiceTo(buyer, 5);
        today(LocalDate.of(2026, 4, 9)); // 29 and 25 days at 14.00 %: 6.84 + 5.90 (615 × 14 × 25 / 36500 = 5.8970)
        assertThat(a.get("number")).isNotNull();
        assertThat(b.get("number")).isNotNull();
        assertThat(balanceOf(buyer).get("interestEstimate").asString()).isEqualTo("12.74");
        // nothing overdue → 0.00; no rate for an overdue day → null (the whole total, never a partial sum)
        UUID fresh = counterparty("Nowy sp. z o.o.", null, true, false);
        directInvoiceTo(fresh, 30);
        assertThat(balanceOf(fresh).get("interestEstimate").asString()).isEqualTo("0.00");
        today(LocalDate.of(2027, 1, 15));
        assertThat(balanceOf(buyer).get("interestEstimate").isNull()).isTrue();
    }

    // ------------------------------------------------------------------------------------------ audit

    @Test
    void auditListsActionsOfAnEntity() throws Exception {
        JsonNode p = paid(transfer("IN", buyer, "100.00", clockDay()));
        clock.advance(Duration.ofSeconds(1));
        cancelPayment(id(p), "pomyłka").andExpect(status().isOk());
        paid(transfer("IN", buyer, "30.00", clockDay())); // another entity

        JsonNode mine = getOk("/finance-audit?entityId=" + id(p));
        assertThat(mine.get("totalElements").asInt()).isEqualTo(2);
        JsonNode newest = mine.get("content").get(0);
        assertThat(newest.get("action").asString()).isEqualTo("PAYMENT_CANCELLED"); // newest first
        assertThat(newest.get("entityType").asString()).isEqualTo("PAYMENT");
        assertThat(newest.get("entityId").asString()).isEqualTo(id(p));
        assertThat(newest.get("entityNumber").asString()).isEqualTo(p.get("number").asString());
        assertThat(newest.get("actorEmail").asString()).isNotBlank();
        assertThat(newest.get("at").asString()).isEqualTo(clock.instant().toString());
        assertThat(newest.get("details").isObject()).isTrue();
        assertThat(mine.get("content").get(1).get("action").asString()).isEqualTo("PAYMENT_POSTED");
        assertThat(mine.get("content").get(1).get("details").get("amount").asString()).isEqualTo("100.00");

        assertThat(getOk("/finance-audit?size=100").get("totalElements").asInt()).isEqualTo(3);
        assertThat(getOk("/finance-audit?entityType=PAYMENT&size=100").get("totalElements").asInt()).isEqualTo(3);
        assertThat(getOk("/finance-audit?entityType=CASH_REGISTER").get("totalElements").asInt()).isZero();
        assertThat(getOk("/finance-audit?entityId=" + UUID.randomUUID()).get("totalElements").asInt()).isZero();
        // Warsaw days, inclusive on both ends
        LocalDate day = clockDay();
        assertThat(getOk("/finance-audit?from=" + day + "&to=" + day).get("totalElements").asInt()).isEqualTo(3);
        assertThat(getOk("/finance-audit?from=" + day.plusDays(1)).get("totalElements").asInt()).isZero();
        assertThat(getOk("/finance-audit?to=" + day.minusDays(1)).get("totalElements").asInt()).isZero();
        assertThat(getOk("/finance-audit?size=1&page=2").get("content").size()).isEqualTo(1);
        // another company sees nothing of it
        JsonNode foreign = body(mvc.perform(as(get(BASE + "/finance-audit"), UUID.randomUUID(), FINANCE))
                .andExpect(status().isOk()));
        assertThat(foreign.get("totalElements").asInt()).isZero();
        getAs("/finance-audit?from=2026-12-02&to=2026-12-01", FINANCE).andExpect(status().isBadRequest());
        getAs("/finance-audit?entityId=nope", FINANCE).andExpect(status().isBadRequest());
        getAs("/finance-audit?entityType=" + "X".repeat(30), FINANCE).andExpect(status().isBadRequest());
        getAs("/finance-audit", "SALES_MANAGER").andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------------------------------ statements and bounds

    @Test
    void balancesStatementCountIndependentOfCounterparties() throws Exception {
        JsonNode inv = directInvoiceTo(buyer, 14);
        payInvoice(buyer, id(inv), "100.00");
        UUID supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
        purchase(supplier, "FV/S/1", "100.00", 1);
        paid(transfer("IN", buyer, "5.00", clockDay())); // an exception exists from the start (an empty page skips a query)
        String path = "/settlements/counterparties?size=100";
        String items = "/settlements/open-items?size=100";
        String exceptions = "/settlements/exceptions?size=100";
        String aging = "/settlements/aging";
        int one = statements.count(() -> call(path));
        int oneItems = statements.count(() -> call(items));
        int oneAging = statements.count(() -> call(aging));
        int oneExceptions = statements.count(() -> call(exceptions));
        for (int i = 0; i < 14; i++) {
            UUID c = counterparty("Kontrahent " + i + " sp. z o.o.", null, true, false);
            paid(transfer("IN", c, "10.00", clockDay()));
            directInvoiceTo(c, 14);
        }
        assertThat(getOk(path).get("totalElements").asInt()).isEqualTo(16);
        assertThat(statements.count(() -> call(path))).isEqualTo(one);
        assertThat(statements.count(() -> call(items))).isEqualTo(oneItems);
        assertThat(statements.count(() -> call(aging))).isEqualTo(oneAging);
        assertThat(statements.count(() -> call(exceptions))).isEqualTo(oneExceptions);
        // one aggregate per side and one for payments, plus the authentication
        assertThat(one).isLessThan(10);
    }

    private void call(String path) {
        try {
            getAs(path, FINANCE).andExpect(status().isOk());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void boundedParameters() throws Exception {
        directInvoiceTo(buyer, 14);
        assertThat(balances("?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(openItems("?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(getOk("/settlements/exceptions?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(getOk("/finance-audit?size=100000").get("size").asInt()).isEqualTo(100);
        assertThat(balances("?size=0").get("size").asInt()).isEqualTo(1);
        assertThat(balances("?size=-5&page=-3").get("page").asInt()).isZero();
        assertThat(balances("?page=2147483647").get("content").size()).isZero();

        for (String bad : List.of("/settlements/counterparties?side=X", "/settlements/counterparties?side=ALLL",
                "/settlements/open-items?side=X", "/settlements/open-items?bucket=X", "/settlements/open-items?bucket=d1_30",
                "/settlements/aging?side=X", "/settlements/aging?side=ALL", "/settlements/counterparties?format=xml",
                "/settlements/open-items?format=xml", "/settlements/aging?format=xml",
                "/settlements/counterparties?q=" + "x".repeat(101), "/settlements/open-items?counterpartyId=nope",
                "/settlements/counterparties/nope")) {
            getAs(bad, FINANCE).andExpect(status().isBadRequest());
        }
        getAs("/settlements/counterparties?side=RECEIVABLE&q=" + "x".repeat(100), FINANCE).andExpect(status().isOk());
        getAs("/settlements/open-items?bucket=D1_30&side=PAYABLE", FINANCE).andExpect(status().isOk());
        getAs("/settlements/counterparties?format=csv&side=X", FINANCE).andExpect(status().isBadRequest());
    }
}
