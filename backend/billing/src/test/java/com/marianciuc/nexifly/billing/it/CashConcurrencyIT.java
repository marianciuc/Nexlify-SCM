package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** The company lock serialises cash documents: no overdraft by a race, gap-free consecutive numbers. */
@Tag("integration")
class CashConcurrencyIT extends SettlementItBase {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D7 = LocalDate.of(2026, 12, 7);

    @BeforeEach
    void clockOnTheSeventh() {
        today(D7);
    }

    /** Runs {@code bodies} at once (all threads wait on one start latch) and returns the responses. */
    private List<MockHttpServletResponse> together(List<Map<String, Object>> bodies) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(bodies.size());
        try {
            CountDownLatch ready = new CountDownLatch(bodies.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (Map<String, Object> body : bodies) {
                Callable<MockHttpServletResponse> call = () -> {
                    ready.countDown();
                    assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                    return send(post(BASE + "/payment-journal"), body, FINANCE).andReturn().getResponse();
                };
                futures.add(pool.submit(call));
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

    @Test
    void twoParallelWithdrawalsOverBalanceOnlyOnePasses() throws Exception {
        String k1 = cashRegister("K1", D1, "500.00");
        List<MockHttpServletResponse> r = together(List.of(cash("OUT", k1, "300.00", D7), cash("OUT", k1, "300.00", D7)));

        assertThat(r).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(201, 409);
        MockHttpServletResponse refused = r.stream().filter(x -> x.getStatus() == 409).findFirst().orElseThrow();
        assertThat(json.readTree(refused.getContentAsString()).get("code").asString())
                .isEqualTo("CASH_INSUFFICIENT_FUNDS");
        JsonNode reg = body(send(get(BASE + "/cash-registers/{id}", k1), null, FINANCE));
        assertThat(reg.get("balance").asString()).isEqualTo("200.00");
        assertThat(paymentRows()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT number FROM payment_entries WHERE company_id = ?", String.class, seller))
                .isEqualTo("KW/K1/2026/0001");
    }

    @Test
    void parallelKpsGetConsecutiveNumbers() throws Exception {
        String k1 = cashRegister("K1", D1, "0.00");
        List<Map<String, Object>> bodies = IntStream.range(0, 10).mapToObj(i -> cash("IN", k1, "1.00", D7)).toList();
        List<MockHttpServletResponse> r = together(bodies);

        assertThat(r).extracting(MockHttpServletResponse::getStatus).containsOnly(201);
        TreeSet<String> numbers = new TreeSet<>();
        for (MockHttpServletResponse x : r) {
            numbers.add(json.readTree(x.getContentAsString()).get("number").asString());
        }
        assertThat(numbers).containsExactlyElementsOf(IntStream.rangeClosed(1, 10)
                .mapToObj(i -> "KP/K1/2026/%04d".formatted(i)).toList());
        JsonNode reg = body(send(get(BASE + "/cash-registers/{id}", k1), null, FINANCE));
        assertThat(reg.get("balance").asString()).isEqualTo("10.00");
        assertThat(reg.get("documentCount").asLong()).isEqualTo(10);
    }
}
