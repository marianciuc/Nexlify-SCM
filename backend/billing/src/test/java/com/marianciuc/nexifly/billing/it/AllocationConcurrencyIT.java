package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import com.marianciuc.nexifly.billing.settlement.SettlementLock;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * The company lock serialises allocations (spec §5.12, Review Focus 1): a payment is never allocated beyond its
 * amount and an invoice never beyond its payable, whichever request comes first. Both requests are proven to block
 * on the company lock before either may run; exactly one passes.
 */
@Tag("integration")
class AllocationConcurrencyIT extends SettlementItBase {

    @Autowired SettlementLock settlementLock;

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today);
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    /**
     * Runs {@code calls} so that they really overlap: the test holds the company lock in its own transaction, starts
     * every call, waits (bounded) until {@code pg_locks} shows each of them blocked on that lock, then lets go. Without
     * the company lock the calls would not wait, the poll would time out and the test fail.
     */
    private List<MockHttpServletResponse> together(List<Callable<MockHttpServletResponse>> calls) throws Exception {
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
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (waitersOnCompanyLock() < calls.size()) {
                assertThat(System.nanoTime()).as("every call blocks on the company lock").isLessThan(deadline);
                assertThat(futures).as("no call may finish while the lock is held").noneMatch(Future::isDone);
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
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

    /** Sessions waiting on this test's company advisory lock (the bigint key is split into classid/objid). */
    private int waitersOnCompanyLock() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_locks
                WHERE locktype = 'advisory' AND NOT granted AND objsubid = 1
                  AND ((classid::bigint << 32) | objid::bigint) = hashtextextended('settlement:' || ?, 0)""",
                Integer.class, seller.toString());
    }

    private Callable<MockHttpServletResponse> allocation(String paymentId, String invoiceId, String amount) {
        return () -> allocate(paymentId, List.of(row("SALES_INVOICE", invoiceId, amount)), null).andReturn()
                .getResponse();
    }

    private String code(List<MockHttpServletResponse> r, int status) throws Exception {
        MockHttpServletResponse refused = r.stream().filter(x -> x.getStatus() == status).findFirst().orElseThrow();
        return json.readTree(refused.getContentAsString()).get("code").asString();
    }

    @Test
    void twoAllocationsOfOnePaymentOverUnallocatedOne409() throws Exception {
        JsonNode fv1 = fv615(buyer);
        JsonNode fv2 = fv615(buyer);
        String pb = paid(transfer("IN", buyer, "100.00", today)).get("id").asString();

        List<MockHttpServletResponse> r = together(List.of(
                allocation(pb, fv1.get("id").asString(), "100.00"),
                allocation(pb, fv2.get("id").asString(), "100.00")));

        assertThat(r).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        assertThat(code(r, 409)).isEqualTo("ALLOCATION_EXCEEDS_PAYMENT");
        assertThat(allocationRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT allocated_amount FROM payment_entries WHERE id = ?::uuid",
                java.math.BigDecimal.class, pb)).isEqualByComparingTo("100.00");
        assertThat(settledOf(fv1.get("id").asString()).add(settledOf(fv2.get("id").asString())))
                .isEqualByComparingTo("100.00");
    }

    @Test
    void twoPaymentsOnOneInvoiceOverOpenOne409() throws Exception {
        String fv = fv615(buyer).get("id").asString();
        String p1 = paid(transfer("IN", buyer, "400.00", today)).get("id").asString();
        String p2 = paid(transfer("IN", buyer, "400.00", today)).get("id").asString();

        // 615.00 open fits one 400.00, the other then finds 215.00
        List<MockHttpServletResponse> r = together(List.of(allocation(p1, fv, "400.00"), allocation(p2, fv, "400.00")));

        assertThat(r).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        assertThat(code(r, 409)).isEqualTo("ALLOCATION_EXCEEDS_OPEN");
        assertThat(allocationRows()).isEqualTo(1);
        assertThat(settledOf(fv)).isEqualByComparingTo("400.00");
        assertThat(paymentStatusOf(fv)).isEqualTo("PARTIALLY_PAID");
    }

    /** Two registrations allocating one invoice: the loser rolls back its payment and its number too. */
    @Test
    void twoRegistrationsOnOneInvoiceOneRollsBack() throws Exception {
        String fv = fv615(buyer).get("id").asString();
        List<Callable<MockHttpServletResponse>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Map<String, Object> in = transfer("IN", buyer, "400.00", today);
            in.put("allocations", List.of(row("SALES_INVOICE", fv, "400.00")));
            calls.add(() -> send(post(BASE + "/payment-journal"), in, FINANCE).andReturn().getResponse());
        }

        List<MockHttpServletResponse> r = together(calls);

        assertThat(r).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 409);
        assertThat(code(r, 409)).isEqualTo("ALLOCATION_EXCEEDS_OPEN");
        assertThat(paymentRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT number FROM payment_entries WHERE company_id = ?", String.class, seller))
                .endsWith("/00001");
        assertThat(settledOf(fv)).isEqualByComparingTo("400.00");
    }
}
