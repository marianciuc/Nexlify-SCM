package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementState;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Base of the settlement integration tests (WS-4): everything of {@link DirectInvoiceItBase} (real PostgreSQL, a fresh
 * seller company per test, JWT helpers) plus a clock the test moves by hand, a statement counter, and the money
 * reconciliation that runs after every test. Later tasks extend this class and never fork it. The inventory
 * references client is a mock ({@link #refs}); {@link #counterparty} stubs it.
 */
@Import(SettlementItBase.Wiring.class)
abstract class SettlementItBase extends DirectInvoiceItBase {

    /** The test clock (primary, so every service reads dates from it) and the JDBC statement counter. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        @Primary
        MutableClock settlementTestClock() {
            return new MutableClock();
        }

        @Bean
        static StatementCounter statementCounter() {
            return new StatementCounter();
        }
    }

    @MockitoBean InventoryRefsClient refs;
    @Autowired MutableClock clock;
    @Autowired StatementCounter statements;
    @Autowired TransactionTemplate tx;
    @Autowired SettlementLock settlementLock;

    /** Sets the clock to 10:00 Warsaw time on {@code day}. */
    void today(LocalDate day) {
        clock.set(day.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant());
    }

    /**
     * A counterparty of the test's seller company: makes the mocked inventory client know it (ACTIVE, 14 days, a
     * fixed address) and returns its id. Restub {@code refs.counterparty(seller, id)} to change or hide it.
     */
    UUID counterparty(String name, String nip, boolean customer, boolean supplier) {
        return counterparty(seller, name, nip, customer, supplier);
    }

    /** As above for another company. */
    UUID counterparty(UUID company, String name, String nip, boolean customer, boolean supplier) {
        UUID id = UUID.randomUUID();
        when(refs.counterparty(eq(company), eq(id))).thenReturn(Optional.of(new CounterpartyData(id, name, null, nip,
                "ul. Długa 5", "80-001", "Gdańsk", "PL", customer, supplier, "ACTIVE", 14)));
        return id;
    }

    /** POST of {@code json} to {@code path} (relative to the billing API base) by the test's seller company with the given roles; the parsed body. */
    JsonNode postJson(String path, String json, String roles) throws Exception {
        String url = path.startsWith(BASE) ? path : BASE + path;
        return body(mvc.perform(as(post(url), seller, roles).contentType(MediaType.APPLICATION_JSON).content(json)));
    }

    // ------------------------------------------------------------------------------------------ cash desk helpers

    static final String FINANCE = "COMPANY_FINANCE";

    /** {@code method} of {@code path} (relative to the billing API base) with a JSON body as the seller with {@code roles}. */
    ResultActions send(MockHttpServletRequestBuilder b, Object body, String roles) throws Exception {
        MockHttpServletRequestBuilder r = as(b, seller, roles);
        if (body != null) {
            r.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : json.writeValueAsString(body));
        }
        return mvc.perform(r);
    }

    /** Creates a register of the seller (by the finance role) and returns its id. */
    String cashRegister(String code, LocalDate openingDate, String openingBalance) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("code", code);
        in.put("name", "Kasa " + code);
        in.put("openingDate", openingDate.toString());
        in.put("openingBalance", openingBalance);
        JsonNode r = body(send(post(BASE + "/cash-registers"), in, FINANCE));
        assertThat(r.has("id")).as("register created: " + r).isTrue();
        return r.get("id").asString();
    }

    /** A cash document of purpose OTHER (no counterparty) as a mutable body: {@code IN} = KP, {@code OUT} = KW. */
    static Map<String, Object> cash(String direction, String registerId, String amount, LocalDate date) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("direction", direction);
        in.put("method", "CASH");
        in.put("purpose", "OTHER");
        in.put("amount", amount);
        in.put("date", date.toString());
        in.put("registerId", registerId);
        in.put("description", "Dokument testowy");
        return in;
    }

    /** A bank transfer of purpose COUNTERPARTY as a mutable body. */
    static Map<String, Object> transfer(String direction, UUID counterpartyId, String amount, LocalDate date) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("direction", direction);
        in.put("method", "BANK_TRANSFER");
        in.put("purpose", "COUNTERPARTY");
        in.put("amount", amount);
        in.put("date", date.toString());
        in.put("counterpartyId", counterpartyId.toString());
        in.put("description", "Zapłata");
        return in;
    }

    /** POST of a payment by the finance role. */
    ResultActions pay(Map<String, Object> in) throws Exception {
        return send(post(BASE + "/payment-journal"), in, FINANCE);
    }

    /** POST of a payment that must be created; its view. */
    JsonNode paid(Map<String, Object> in) throws Exception {
        JsonNode r = body(pay(in));
        assertThat(r.has("number")).as("payment created: " + r).isTrue();
        return r;
    }

    ResultActions cancelPayment(String id, String reason) throws Exception {
        return send(post(BASE + "/payment-journal/{id}/cancel", id), Map.of("reason", reason), FINANCE);
    }

    /** Payment rows of the seller. */
    int paymentRows() {
        return jdbc.queryForObject("SELECT count(*) FROM payment_entries WHERE company_id = ?", Integer.class, seller);
    }

    /** Numbering rows of the seller (any series). */
    int settlementSequences() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(last_no), 0) FROM settlement_sequences WHERE company_id = ?",
                Integer.class, seller);
    }

    /** Finance audit actions of the seller, sorted by name (the test clock stands still, so `at` does not order them). */
    List<String> auditActions() {
        return jdbc.queryForList("SELECT action FROM finance_audit WHERE company_id = ? ORDER BY action", String.class,
                seller);
    }

    // ------------------------------------------------------------------------------------------ allocation helpers

    /** The clock's day in Warsaw. */
    LocalDate clockDay() {
        return LocalDate.now(clock);
    }

    /**
     * Issues (as the sales manager) a DIRECT invoice of {@code quantity} × {@code unitNet} at 23 % to the buyer
     * {@code counterpartyId}, all goods issued on the clock's day; {@code termDays} sets the due date. E.g. 5 ×
     * "100.0000" = net "500.00" → gross 615.00. Returns the invoice view.
     */
    JsonNode directInvoice(UUID counterpartyId, int quantity, String unitNet, String lineNet, int termDays,
                           boolean splitPayment) throws Exception {
        Order o = new Order();
        o.paymentTermDays = termDays;
        o.counterparty = new InvoiceSource.Counterparty(counterpartyId, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        UUID line = o.line("A", "szt.", quantity, quantity, unitNet, lineNet, "23");
        o.wz(line, quantity, clockDay()).publish();
        JsonNode inv = body(mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"DIRECT\",\"splitPayment\":%s}"
                        .formatted(o.id, splitPayment))));
        assertThat(inv.has("number")).as("invoice issued: " + inv).isTrue();
        return inv;
    }

    /** FV 5 × 100.00 at 23 %: gross 615.00, due in 14 days, not MPP. */
    JsonNode fv615(UUID counterpartyId) throws Exception {
        return directInvoice(counterpartyId, 5, "100.0000", "500.00", 14, false);
    }

    /** One allocation row as a request body element. */
    static Map<String, Object> row(String targetType, String targetId, String amount) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("targetType", targetType);
        r.put("targetId", targetId);
        r.put("amount", amount);
        return r;
    }

    /** {@code POST /payment-journal/{id}/allocations} with explicit rows by the finance role. */
    ResultActions allocate(String paymentId, List<Map<String, Object>> rows, List<String> acknowledged)
            throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("allocations", rows);
        if (acknowledged != null) {
            in.put("acknowledgedWarnings", acknowledged);
        }
        return send(post(BASE + "/payment-journal/{id}/allocations", paymentId), in, FINANCE);
    }

    ResultActions release(String allocationId, String reason) throws Exception {
        return send(post(BASE + "/payment-allocations/{id}/release", allocationId),
                reason == null ? "{}" : Map.of("reason", reason), FINANCE);
    }

    /** {@code settled_amount} of an invoice. */
    BigDecimal settledOf(String invoiceId) {
        return jdbc.queryForObject("SELECT settled_amount FROM invoices WHERE id = ?::uuid", BigDecimal.class, invoiceId);
    }

    /** The derived payment status of a direct invoice, from its stored amounts. */
    String paymentStatusOf(String invoiceId) {
        return jdbc.queryForObject("SELECT gross_amount - credited_amount AS payable, settled_amount FROM invoices"
                + " WHERE id = ?::uuid", (rs, i) -> InvoiceSettlementState.status(true, rs.getBigDecimal("payable"),
                rs.getBigDecimal("settled_amount")).name(), invoiceId);
    }

    /** Allocation rows of the seller (live and released). */
    int allocationRows() {
        return jdbc.queryForObject("SELECT count(*) FROM payment_allocations WHERE company_id = ?", Integer.class, seller);
    }

    // ------------------------------------------------------------------------------------------ concurrency

    /**
     * Runs {@code calls} so that they really overlap: the test holds the company lock in its own transaction, starts
     * every call, waits (bounded) until {@code pg_locks} shows each of them blocked on that lock, then lets go. Without
     * the company lock the calls would not wait, the poll would time out and the test fail.
     */
    List<MockHttpServletResponse> overlapping(List<Callable<MockHttpServletResponse>> calls) throws Exception {
        return overlapping(calls, false);
    }

    /**
     * As {@link #overlapping(List)}, but each call is started only after the previous one is seen waiting, so they queue
     * on the company lock in list order. PostgreSQL grants a released lock to its waiters first come, first served, so
     * the calls then run in exactly that order: both outcomes of a race can be pinned.
     */
    List<MockHttpServletResponse> overlappingInOrder(List<Callable<MockHttpServletResponse>> calls) throws Exception {
        return overlapping(calls, true);
    }

    private List<MockHttpServletResponse> overlapping(List<Callable<MockHttpServletResponse>> calls, boolean inOrder)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size() + 1);
        try {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch letGo = new CountDownLatch(1);
            Future<?> holder = pool.submit(() -> tx.executeWithoutResult(s -> {
                settlementLock.lock(seller);
                held.countDown();
                try {
                    assertThat(letGo.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).as("test holds the company lock").isTrue();
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (Callable<MockHttpServletResponse> call : calls) {
                futures.add(pool.submit(call));
                if (inOrder) {
                    awaitWaiters(futures.size(), futures);
                }
            }
            awaitWaiters(calls.size(), futures);
            assertThat(futures).noneMatch(Future::isDone);
            letGo.countDown();
            holder.get(30, TimeUnit.SECONDS);
            List<MockHttpServletResponse> out = new ArrayList<>();
            for (Future<MockHttpServletResponse> f : futures) {
                out.add(f.get(30, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Waits (bounded, 10 s) until {@code n} sessions wait on the company lock; no call may finish meanwhile. */
    private void awaitWaiters(int n, List<Future<MockHttpServletResponse>> futures) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (waitersOnCompanyLock() < n) {
            assertThat(System.nanoTime()).as("every call blocks on the company lock").isLessThan(deadline);
            assertThat(futures).as("no call may finish while the lock is held").noneMatch(Future::isDone);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    /** Sessions waiting on this test's company advisory lock (the bigint key is split into classid/objid). */
    int waitersOnCompanyLock() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_locks
                WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
                  AND ((classid::bigint << 32) | objid::bigint) = hashtextextended('settlement:' || ?, 0)""",
                Integer.class, seller.toString());
    }

    @AfterEach
    void reconciled() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).as("money reconciliation").isEmpty();
    }
}
