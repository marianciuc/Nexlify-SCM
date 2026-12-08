package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import com.marianciuc.nexifly.billing.direct.InvoiceSource;
import com.marianciuc.nexifly.billing.direct.OrderLock;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissionProcessor;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The KSeF job and settlements on one invoice (WS-4 review focus 1): the job takes only the order lock and never
 * touches {@code settled_amount}; an allocation takes the company lock, then the same order lock, then re-reads. Run
 * together they serialise on the order lock and neither overwrites the other ({@code @Version} on the invoice).
 *
 * <p>Its context (fake KSeF, its own clock, the references mock) is shared with no other class: it is closed after
 * the class so its connection pool does not stay open next to the cached ones (one PostgreSQL for all contexts).
 */
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {"billing.ksef.mode=fake", "billing.ksef.allow-fake=true"})
@Import(KsefSettlementIT.Wiring.class)
class KsefSettlementIT extends KsefSubmissionItBase {

    /** A clock that stands still on a whole second (stored timestamps compare exactly); the run budget is measured on it. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        MutableClock ksefSettlementClock() {
            return new MutableClock();
        }
    }

    @Autowired MutableClock clock;
    @Autowired TransactionTemplate tx;
    @Autowired OrderLock orderLock;
    @MockitoBean InventoryRefsClient refs;

    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        clock.set(Instant.now().truncatedTo(ChronoUnit.SECONDS));
        buyer = UUID.randomUUID();
        when(refs.counterparty(eq(seller), eq(buyer))).thenReturn(Optional.of(new CounterpartyData(buyer,
                "Hurtownia Bałtyk sp. z o.o.", null, "5833012343", "ul. Długa 5", "80-001", "Gdańsk", "PL", true, false,
                "ACTIVE", 14)));
    }

    @AfterEach
    void reconciled() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).as("money reconciliation").isEmpty();
    }

    @Test
    void ksefJobConcurrentWithAllocationKeepsSettled() throws Exception {
        enableKsef();
        Order o = issuedOrder(10); // 10 × 10.00 net at 23 %: gross 123.00
        o.counterparty = new InvoiceSource.Counterparty(buyer, "Hurtownia Bałtyk sp. z o.o.", "5833012343",
                "ul. Długa 5", "80-001", "Gdańsk", "PL");
        o.publish();
        JsonNode inv = invoice(o);
        String invoiceId = id(inv);
        assertThat(inv.get("gross").asString()).isEqualTo("123.00");
        assertThat(run().sent()).isEqualTo(1);
        assertThat(ksefStatus(invoiceId)).isEqualTo("SENT"); // the next run polls and records ACCEPTED
        String payment = paidTransfer("100.00");

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch letGo = new CountDownLatch(1);
            Future<?> holder = pool.submit(() -> tx.executeWithoutResult(s -> {
                orderLock.lock(o.id); // the latch: the order lock both of them need
                held.countDown();
                try {
                    assertThat(letGo.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            Future<KsefSubmissionProcessor.Run> job = pool.submit(this::run);
            Future<MockHttpServletResponse> allocation = pool.submit(() -> mvc.perform(as(
                    post(BASE + "/payment-journal/{id}/allocations", payment), seller, "COMPANY_FINANCE")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"allocations\":[{\"targetType\":\"SALES_INVOICE\",\"targetId\":\"%s\",\"amount\":\"100.00\"}]}"
                            .formatted(invoiceId))).andReturn().getResponse());
            awaitWaitersOnOrderLock(o.id, 2);
            assertThat(job.isDone()).isFalse();
            assertThat(allocation.isDone()).isFalse();
            letGo.countDown();
            holder.get(30, TimeUnit.SECONDS);

            assertThat(job.get(30, TimeUnit.SECONDS).polled()).isEqualTo(1);
            MockHttpServletResponse allocated = allocation.get(30, TimeUnit.SECONDS);
            assertThat(allocated.getStatus()).as(allocated.getContentAsString()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }

        Map<String, Object> row = invoiceRow(invoiceId);
        assertThat(row.get("ksef_status")).isEqualTo("ACCEPTED");
        assertThat((BigDecimal) row.get("settled_amount")).isEqualByComparingTo("100.00");
        JsonNode after = view(invoiceId);
        assertThat(after.get("settled").asString()).isEqualTo("100.00");
        assertThat(after.get("open").asString()).isEqualTo("23.00");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PARTIALLY_PAID");
    }

    /** A bank transfer IN of the buyer without allocations; its id. */
    private String paidTransfer(String amount) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("direction", "IN");
        in.put("method", "BANK_TRANSFER");
        in.put("purpose", "COUNTERPARTY");
        in.put("amount", amount);
        in.put("date", TODAY.toString());
        in.put("counterpartyId", buyer.toString());
        in.put("description", "Zapłata");
        JsonNode p = body(mvc.perform(as(post(BASE + "/payment-journal"), seller, "COMPANY_FINANCE")
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(in)))
                .andExpect(status().isCreated()));
        return id(p);
    }

    /** Waits (bounded, 10 s) until {@code n} sessions wait on the order lock of {@code orderId}. */
    private void awaitWaitersOnOrderLock(UUID orderId, int n) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbc.queryForObject("""
                SELECT count(*) FROM pg_locks
                WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
                  AND ((classid::bigint << 32) | objid::bigint) = hashtextextended('direct-invoice:' || ?, 0)""",
                Integer.class, orderId.toString()) < n) {
            assertThat(System.nanoTime()).as("the job and the allocation both wait on the order lock").isLessThan(deadline);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
    }
}
