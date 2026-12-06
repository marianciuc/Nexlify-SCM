package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Concurrency of the issue path. Lock order of a document operation is document -> batches -> order row; the order
 * commands hold the order row and never wait for a batch, so none of these races may end in a deadlock (a 500).
 */
@Tag("integration")
class SalesOrderConcurrencyIT extends SalesIssueItBase {

    /** Runs the calls at the same moment; returns their responses. */
    List<MockHttpServletResponse> race(List<Callable<MockHttpServletResponse>> calls) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(calls.size());
        CyclicBarrier start = new CyclicBarrier(calls.size());
        try {
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (Callable<MockHttpServletResponse> c : calls) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return c.call();
                }));
            }
            List<MockHttpServletResponse> out = new ArrayList<>();
            for (Future<MockHttpServletResponse> f : futures) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    Callable<MockHttpServletResponse> posting(String doc, int... quantities) throws Exception {
        String body = wzBody(doc, quantities);
        return () -> postWz(body, SUPERVISOR).andReturn().getResponse();
    }

    @Test
    void twoOrdersCompetingForOneBatchPostExactlyOne() throws Exception {
        String p = product("CC-1", null);
        batch(p, 10, "B1", null, "1.00");
        String a = confirmed(line(p, null, 6, "5.00", "null"));
        String b = confirmed(line(p, null, 6, "5.00", "null"));
        String da = issued(a);
        String db = issued(b);

        List<MockHttpServletResponse> res = race(List.of(posting(da, 6), posting(db, 6)));

        List<Integer> codes = res.stream().map(MockHttpServletResponse::getStatus).sorted().toList();
        assertThat(codes).containsExactly(200, 422);
        MockHttpServletResponse failed = res.stream().filter(r -> r.getStatus() == 422).findFirst().orElseThrow();
        assertThat(failed.getContentAsString()).contains("Quantity above the available batch stock");
        assertThat(onHand()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(reserved), 0) FROM batches WHERE seller_company_id = ?",
                Long.class, company)).isZero();
        assertThat(jdbc.queryForObject("SELECT min(on_hand) FROM batches WHERE seller_company_id = ?", Integer.class,
                company)).isGreaterThanOrEqualTo(0);
        assertThat(List.of(docStatus(da), docStatus(db))).containsExactlyInAnyOrder("POSTED", "DRAFT");
        assertThat(List.of(orderStatus(a), orderStatus(b))).containsExactlyInAnyOrder("ISSUED", "CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_line_facts WHERE company_id = ?", Integer.class,
                company)).isEqualTo(1);
    }

    int onHand() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(on_hand), 0) FROM batches WHERE seller_company_id = ?",
                Integer.class, company);
    }

    /** Posting the next WZ while the previous one is reversed: both take the batch rows, then the order row. */
    @Test
    void postAndStornoOfTheSameOrderSerialiseWithoutDeadlock() throws Exception {
        String p = product("CC-2", null);
        batch(p, 40, "B1", null, "1.00");
        for (int round = 0; round < 6; round++) {
            String order = confirmed(line(p, null, 10, "5.00", "null"));
            String first = issued(order);
            postDraft(first, 6);
            String second = issued(order);

            List<MockHttpServletResponse> res = race(List.of(posting(second, 4), () -> storno(first, SUPERVISOR)
                    .andReturn().getResponse()));

            assertThat(res.get(0).getStatus()).as("post, round " + round).isEqualTo(200);
            assertThat(res.get(1).getStatus()).as("storno, round " + round).isEqualTo(204);
            assertThat(issuedBase(orderLines(order).getFirst())).isEqualTo(4);
            assertThat(orderStatus(order)).isEqualTo("PARTIALLY_ISSUED");
            assertThat(jdbc.queryForObject("""
                    SELECT COALESCE(SUM(f.base_quantity), 0) FROM trade_line_facts f
                    WHERE f.order_id = ?::uuid AND f.reversed_at IS NULL""", Integer.class, order)).isEqualTo(4);
        }
    }

    /** Order commands against a posting of the same order: whatever the interleaving, nothing deadlocks or 500s. */
    @Test
    void orderCommandsAgainstAPostingNeverDeadlock() throws Exception {
        String p = product("CC-3", null);
        batch(p, 400, "B1", null, "1.00");
        for (int round = 0; round < 6; round++) {
            String order = confirmed(line(p, null, 10, "5.00", "null"));
            String doc = issued(order);

            List<MockHttpServletResponse> res = race(List.of(posting(doc, 4),
                    () -> verbAsSales(order, "cancel"), () -> verbAsSales(order, "close"),
                    () -> issue(order, company, SUPERVISOR).andReturn().getResponse()));

            for (MockHttpServletResponse r : res) {
                assertThat(r.getStatus()).as("round " + round + " " + r.getContentAsString()).isLessThan(500);
            }
            assertThat(res.get(0).getStatus()).isEqualTo(200);
            assertThat(res.get(1).getStatus()).isEqualTo(409); // a draft WZ is open, or the order is already issued
            assertThat(res.get(3).getStatus()).isIn(201, 409); // a second draft only once the posting has committed
            assertThat(orderStatus(order)).isIn("PARTIALLY_ISSUED", "CLOSED");
            assertThat(issuedBase(orderLines(order).getFirst())).isEqualTo(4);
        }
    }

    MockHttpServletResponse verbAsSales(String order, String verb) throws Exception {
        return verb(order, verb).andReturn().getResponse();
    }
}
