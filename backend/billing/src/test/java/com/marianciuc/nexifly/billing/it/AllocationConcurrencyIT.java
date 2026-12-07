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

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * The company lock serialises allocations (spec §5.12, Review Focus 1): a payment is never allocated beyond its
 * amount and an invoice never beyond its payable, whichever request comes first. Outcomes are deterministic: both
 * requests wait on one latch, exactly one passes.
 */
@Tag("integration")
class AllocationConcurrencyIT extends SettlementItBase {

    private LocalDate today;
    private UUID buyer;

    @BeforeEach
    void clockAndBuyer() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today);
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
    }

    /** Runs {@code calls} at once (all threads wait on one start latch) and returns the responses. */
    private List<MockHttpServletResponse> together(List<Callable<MockHttpServletResponse>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        try {
            CountDownLatch ready = new CountDownLatch(calls.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (Callable<MockHttpServletResponse> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<MockHttpServletResponse> out = new ArrayList<>();
            for (Future<MockHttpServletResponse> f : futures) {
                out.add(f.get(30, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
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
