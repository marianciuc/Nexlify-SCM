package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Issuing pro forma and VAT invoices from a sales order (WS-3 Task 4; Review Focus 4). */
class DirectInvoiceIssueIT extends DirectInvoiceItBase {

    @Autowired DocumentNumbers numbers;
    @Autowired TransactionTemplate tx;

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    // ------------------------------------------------------------------------------------------ pro forma

    @Test
    void proformaCoversWholeOrderWithSeriesPro() throws Exception {
        Order o = new Order();
        o.status = "DRAFT";
        o.line("A", "szt.", 10, 10, "10.0000", "100.00", "23");
        o.line("B", "karton", 2, 24, "12.5000", "25.00", "8");
        o.publish();

        JsonNode inv = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));

        assertThat(inv.get("number").asString()).isEqualTo("PRO/" + period() + "/0001");
        assertThat(inv.get("kind").asString()).isEqualTo("PROFORMA");
        assertThat(inv.get("faKind").isNull()).isTrue();
        assertThat(inv.get("status").asString()).isEqualTo("ISSUED");
        assertThat(inv.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(inv.get("salesOrderId").asString()).isEqualTo(o.id.toString());
        assertThat(inv.get("salesOrderNumber").isNull()).isTrue(); // a DRAFT has no number yet
        assertThat(inv.get("lines")).hasSize(2);
        assertThat(inv.get("lines").get(1).get("quantity").asString()).isEqualTo("2");
        assertThat(inv.get("lines").get(1).get("unit").asString()).isEqualTo("karton");
        assertThat(inv.get("lines").get(1).get("unitPriceNet").asString()).isEqualTo("12.5000");
        assertThat(inv.get("net").asString()).isEqualTo("125.00");
        assertThat(inv.get("vat").asString()).isEqualTo("25.00"); // 23.00 + 2.00
        assertThat(inv.get("gross").asString()).isEqualTo("150.00");
        assertThat(inv.get("totals")).hasSize(2);
        assertThat(inv.get("seller").get("name").asString()).isEqualTo("Agro-Pol sp. z o.o.");
        assertThat(inv.get("bankAccount").asString()).isEqualTo("PL27114020040000300201355387");
        assertThat(inv.get("paymentMethod").asString()).isEqualTo("PRZELEW");
        assertThat(inv.get("actions").get("canCancel").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT source_type FROM invoices WHERE id = ?::uuid", String.class,
                inv.get("id").asString())).isEqualTo("SALES_ORDER");
        // a pro forma invoices no quantity
        assertThat(body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", o.id), seller, "SALES_MANAGER")))
                .get("lines")).isEmpty();
    }

    @Test
    void proformaOnCancelledOrderIs409() throws Exception {
        Order o = new Order();
        o.status = "CANCELLED";
        o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.publish();
        issue(o.id, "PROFORMA").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_ORDER_STATUS_INVALID"));

        o.status = "CLOSED";
        o.publish();
        issue(o.id, "PROFORMA").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_ORDER_STATUS_INVALID"));
        assertThat(invoiceRows()).isZero();
    }

    /** The snapshot returns orders in any status: DIRECT itself refuses DRAFT and CANCELLED. */
    @Test
    void directOnDraftOrCancelledOrderIs409() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 2, 2, "1.0000", "2.00", "23");
        o.wz(l, 2, TODAY);
        for (String s : List.of("DRAFT", "CANCELLED")) {
            o.status = s;
            o.publish();
            issue(o.id, "DIRECT").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVOICE_ORDER_STATUS_INVALID"));
        }
        o.status = "CLOSED";
        o.publish();
        issue(o.id, "DIRECT").andExpect(status().isCreated());
    }

    @Test
    void proformaWithUnpricedLineIs422() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.line("B", "szt.", 1, 1, null, null, "23");
        o.publish();

        issue(o.id, "PROFORMA").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ORDER_PRICE_MISSING"));
        assertThat(sequence("PRO")).isZero();
    }

    @Test
    void unknownKindAndUnknownPaymentMethodAre422() throws Exception {
        Order o = new Order();
        o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.publish();

        issue(o.id, "GOODS").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_KIND_INVALID"));
        // an advance without amount and payment date is refused by its own rule (Task 6)
        issue(o.id, "ADVANCE").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_ADVANCE_AMOUNT_INVALID"));
        mvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/direct-invoices"),
                        seller, "SALES_MANAGER").contentType("application/json")
                        .content("{\"salesOrderId\":\"%s\",\"kind\":\"PROFORMA\",\"paymentMethod\":\"BLIK\"}".formatted(o.id)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_PAYMENT_METHOD_INVALID"));
        mvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(BASE + "/direct-invoices"),
                        seller, "SALES_MANAGER").contentType("application/json")
                        .content("{\"salesOrderId\":\"%s\",\"kind\":\"PROFORMA\",\"paymentMethod\":\"karta\",\"splitPayment\":true}"
                                .formatted(o.id)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentMethod").value("KARTA"))
                .andExpect(jsonPath("$.splitPayment").value(true));
    }

    // ------------------------------------------------------------------------------------------ VAT invoice

    @Test
    void directInvoicesIssuedNotYetInvoiced() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "10.0000", "100.00", "23");
        o.wz(l, 6, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("number").asString()).isEqualTo("FV/" + period() + "/00001");
        assertThat(inv.get("faKind").asString()).isEqualTo("VAT");
        assertThat(inv.get("salesOrderNumber").asString()).isEqualTo(o.number);
        assertThat(inv.get("lines")).hasSize(1);
        JsonNode line = inv.get("lines").get(0);
        assertThat(line.get("quantity").asString()).isEqualTo("6");
        assertThat(line.get("salesOrderLineId").asString()).isEqualTo(l.toString());
        assertThat(line.get("net").asString()).isEqualTo("60.00");
        assertThat(inv.get("gross").asString()).isEqualTo("73.80");

        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOTHING_TO_INVOICE"));

        JsonNode invoicing = body(mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", o.id), seller,
                "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk()));
        assertThat(invoicing.get("invoices")).hasSize(1);
        assertThat(invoicing.get("lines").get(0).get("orderLineId").asString()).isEqualTo(l.toString());
        assertThat(invoicing.get("lines").get(0).get("invoicedBase").asInt()).isEqualTo(6);
        assertThat(invoicing.get("advancesGross").asString()).isEqualTo("0.00");
        assertThat(invoicing.get("coveredByAdvances").asBoolean()).isFalse();
    }

    @Test
    void fvCounterIsSharedWithMarketplace() throws Exception {
        String marketplace = tx.execute(s -> numbers.next(seller, "FV"));
        assertThat(marketplace).isEqualTo("FV/" + period() + "/00001");
        Order o = new Order();
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        issue(o.id, "DIRECT").andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value("FV/" + period() + "/00002"));
    }

    @Test
    void threePartialInvoicesSumToLineNetToTheGrosz() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 3, 3, "3.3367", "10.01", "23");
        List<String> nets = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            o.wz(l, 1, TODAY).publish();
            nets.add(body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("net").asString());
        }

        assertThat(nets).containsExactly("3.34", "3.33", "3.34");
        BigDecimal sum = jdbc.queryForObject("SELECT sum(net_amount) FROM invoices WHERE issuer_company_id = ?",
                BigDecimal.class, seller);
        assertThat(sum).isEqualByComparingTo("10.01");
    }

    @Test
    void cartonLineInOrderUnitWhenDivisibleElseBaseUnit() throws Exception {
        Order o = new Order();
        UUID l = o.line("K", "karton", 3, 36, "24.0000", "72.00", "23");
        o.wz(l, 24, TODAY).publish();

        JsonNode first = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("lines").get(0);
        assertThat(first.get("quantity").asString()).isEqualTo("2");
        assertThat(first.get("unit").asString()).isEqualTo("karton");
        assertThat(first.get("unitPriceNet").asString()).isEqualTo("24.0000");
        assertThat(first.get("net").asString()).isEqualTo("48.00");

        o.wz(l, 6, TODAY).publish();
        JsonNode second = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("lines").get(0);
        assertThat(second.get("quantity").asString()).isEqualTo("6");
        assertThat(second.get("unit").asString()).isEqualTo("szt.");
        assertThat(second.get("unitPriceNet").asString()).isEqualTo("2.0000");
        assertThat(second.get("net").asString()).isEqualTo("12.00");
        assertThat(jdbc.queryForList("""
                SELECT l.base_quantity FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id
                WHERE i.issuer_company_id = ? ORDER BY i.number""", Integer.class, seller)).containsExactly(24, 6);
    }

    @Test
    void saleDateIsLastCoveredWzOrPeriod() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "1.0000", "10.00", "23");
        o.wz(l, 5, TODAY.minusDays(3)).wz(l, 5, TODAY.minusDays(1)).publish();

        JsonNode period = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(period.get("saleDateFrom").asString()).isEqualTo(TODAY.minusDays(3).toString());
        assertThat(period.get("saleDate").asString()).isEqualTo(TODAY.minusDays(1).toString());

        Order single = new Order();
        UUID s = single.line("B", "szt.", 4, 4, "1.0000", "4.00", "23");
        single.wz(s, 4, TODAY.minusDays(2)).publish();
        JsonNode one = body(issue(single.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(one.get("saleDateFrom").isNull()).isTrue();
        assertThat(one.get("saleDate").asString()).isEqualTo(TODAY.minusDays(2).toString());
    }

    @Test
    void buyerWithoutNipIsAccepted() throws Exception {
        Order o = new Order();
        o.counterparty = new InvoiceSource.Counterparty(UUID.randomUUID(), "Jan Kowalski", null, "ul. Krótka 1",
                "00-001", "Warszawa", "PL");
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("buyer").get("nip").isNull()).isTrue();
        assertThat(inv.get("buyer").get("name").asString()).isEqualTo("Jan Kowalski");
        assertThat(inv.get("buyer").get("city").asString()).isEqualTo("Warszawa");
        assertThat(inv.get("counterpartyId").asString()).isEqualTo(o.counterparty.id().toString());
        assertThat(inv.get("ksefStatus").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(jdbc.queryForObject("SELECT buyer_address FROM invoices WHERE id = ?::uuid", String.class,
                inv.get("id").asString())).isEqualTo("ul. Krótka 1, 00-001 Warszawa");
    }

    @Test
    void dueDateIsIssueDatePlusPaymentTerm() throws Exception {
        Order o = new Order();
        o.paymentTermDays = 21;
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("dueDate").asString()).isEqualTo(TODAY.plusDays(21).toString());
        assertThat(jdbc.queryForObject("SELECT due_at FROM invoices WHERE id = ?::uuid", java.sql.Timestamp.class,
                inv.get("id").asString()).toInstant())
                .isEqualTo(TODAY.plusDays(21).atStartOfDay(NexlifyTime.ZONE).toInstant());
        assertThat(jdbc.queryForObject("SELECT payment_term_days FROM invoices WHERE id = ?::uuid", Integer.class,
                inv.get("id").asString())).isEqualTo(21);
    }

    // ------------------------------------------------------------------------------------------ cancel

    @Test
    void cancelledInvoiceQuantityCanBeInvoicedAgainAndNumberIsNotReused() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "1.0000", "10.00", "23");
        o.wz(l, 6, TODAY).publish();
        JsonNode first = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        cancel(first.get("id").asString()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.actions.canCancel").value(false));
        JsonNode again = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(again.get("number").asString()).isEqualTo("FV/" + period() + "/00002");
        assertThat(again.get("lines").get(0).get("quantity").asString()).isEqualTo("6");
    }

    @Test
    void cancelProformaAndNotApplicableAllowed() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 2, 2, "1.0000", "2.00", "23");
        o.wz(l, 2, TODAY).publish();
        String proforma = body(issue(o.id, "PROFORMA").andExpect(status().isCreated())).get("id").asString();
        String direct = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();

        cancel(proforma).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        cancel(direct).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));

        String rejected = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        jdbc.update("UPDATE invoices SET ksef_status = 'REJECTED' WHERE id = ?::uuid", rejected);
        cancel(rejected).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void cancelWhenKsefPendingSentOrAcceptedIs409() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();
        String id = body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();

        for (String ksef : List.of("PENDING", "SENT", "ACCEPTED")) {
            jdbc.update("UPDATE invoices SET ksef_status = ? WHERE id = ?::uuid", ksef, id);
            // KSeF still has it in hand: wait; accepted (spec §11.4): correct it instead
            cancel(id).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(
                    "ACCEPTED".equals(ksef) ? "INVOICE_CANCEL_NOT_ALLOWED" : "INVOICE_KSEF_IN_PROGRESS"));
            read(id).andExpect(jsonPath("$.actions.canCancel").value(false));
        }
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?::uuid", String.class, id)).isEqualTo("ISSUED");
    }

    // ------------------------------------------------------------------------------------------ Review Focus 4

    @Test
    void inventoryDownIs503AndConsumesNoNumber() throws Exception {
        Order ok = new Order();
        UUID l = ok.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        ok.wz(l, 1, TODAY).publish();
        issue(ok.id, "DIRECT").andExpect(status().isCreated());
        assertThat(sequence("FV")).isEqualTo(1);

        UUID down = UUID.randomUUID();
        doThrow(unavailable()).when(inventory).fetch(seller, down);
        issue(down, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));

        assertThat(sequence("FV")).isEqualTo(1);
        assertThat(invoiceRows()).isEqualTo(1);
    }

    /** users unreachable (disabled here) and no local snapshot of the seller → 503, nothing numbered. */
    @Test
    void sellerWithoutProfileIs503AndConsumesNoNumber() throws Exception {
        jdbc.update("DELETE FROM company_profiles WHERE company_id = ?", seller);
        Order o = new Order();
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        issue(o.id, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(sequence("FV")).isZero();
        assertThat(invoiceRows()).isZero();
    }

    /** inventory hides a counterparty of another company (null): never invoice an unknown buyer. */
    @Test
    void snapshotWithoutCounterpartyIs503() throws Exception {
        Order o = new Order();
        o.counterparty = null;
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        issue(o.id, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(invoiceRows()).isZero();
    }

    /** inventory lost the product of a line (null sku): no nameless "—" line, 503 like a missing counterparty. */
    @Test
    void lineWithProductMissingFromSnapshotIs503AndConsumesNoNumber() throws Exception {
        Order o = new Order();
        UUID l = o.line(null, "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();

        issue(o.id, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        issue(o.id, "PROFORMA").andExpect(status().isServiceUnavailable());
        assertThat(invoiceRows()).isZero();
        assertThat(sequence("FV")).isZero();
    }

    @Test
    void sameIdempotencyKeyAfterRecoveryIssuesOnce() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY);
        String key = "issue-" + UUID.randomUUID();
        doThrow(unavailable()).when(inventory).fetch(seller, o.id);

        issue(o.id, "DIRECT", key).andExpect(status().isServiceUnavailable());
        o.publish();
        String number = body(issue(o.id, "DIRECT", key).andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotency-Replayed"))).get("number").asString();
        JsonNode replay = body(issue(o.id, "DIRECT", key).andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Replayed", "true")));

        assertThat(number).isEqualTo("FV/" + period() + "/00001");
        assertThat(replay.get("number").asString()).isEqualTo(number);
        assertThat(invoiceRows()).isEqualTo(1);
    }

    @Test
    void concurrentIssueForOneOrderInvoicesQuantityOnce() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "1.0000", "10.00", "23");
        o.wz(l, 10, TODAY);
        InvoiceSource snapshot = o.snapshot();
        doAnswer(inv -> {
            Thread.sleep(300); // both requests would be inside "plan" at once without the order lock
            return snapshot;
        }).when(inventory).fetch(seller, o.id);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return issue(o.id, "DIRECT").andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("""
                SELECT sum(l.base_quantity) FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id
                WHERE i.issuer_company_id = ? AND i.kind = 'DIRECT'""", Integer.class, seller)).isEqualTo(10);
        assertThat(invoiceRows()).isEqualTo(1);
    }

    @Test
    void stornoAfterInvoiceNeverProducesNegativeLines() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 10, 10, "1.0000", "10.00", "23");
        UUID m = o.line("B", "szt.", 5, 5, "2.0000", "10.00", "23");
        o.wz(l, 6, TODAY).wz(l, 4, TODAY).publish();
        issue(o.id, "DIRECT").andExpect(status().isCreated());

        o.stornoLast().publish();
        issue(o.id, "DIRECT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVOICE_NOTHING_TO_INVOICE"));

        // another line issued meanwhile: only it is invoiced, the stornoed line gets no (negative) line
        o.wz(m, 2, TODAY).publish();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(inv.get("lines")).hasSize(1);
        assertThat(inv.get("lines").get(0).get("salesOrderLineId").asString()).isEqualTo(m.toString());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id
                WHERE i.issuer_company_id = ? AND (l.quantity < 0 OR l.base_quantity < 0 OR l.net_amount < 0)""",
                Integer.class, seller)).isZero();
    }

    // ------------------------------------------------------------------------------------------ visibility

    @Test
    void foreignOrderIs404() throws Exception {
        UUID foreign = UUID.randomUUID();
        doThrow(new NotFoundException("SALES_ORDER_NOT_FOUND", "Sales order not found")).when(inventory)
                .fetch(seller, foreign);

        issue(foreign, "DIRECT").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_NOT_FOUND"));
        assertThat(invoiceRows()).isZero();
    }

    @Test
    void directInvoiceVisibleThroughExistingInvoiceEndpointsToSellerOnly() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 1, 1, "1.0000", "1.00", "23");
        o.wz(l, 1, TODAY).publish();
        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        String id = inv.get("id").asString();

        mvc.perform(as(get(BASE + "/invoices/{id}", id), seller, "COMPANY_FINANCE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(inv.get("number").asString()))
                .andExpect(jsonPath("$.kind").value("DIRECT"));
        mvc.perform(as(get(BASE + "/invoices/{id}", id), UUID.randomUUID(), "COMPANY_FINANCE"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    private static DomainException unavailable() {
        return new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                "inventory is unavailable");
    }
}
