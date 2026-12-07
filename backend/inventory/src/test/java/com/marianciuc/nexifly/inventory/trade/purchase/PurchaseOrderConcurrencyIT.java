package com.marianciuc.nexifly.inventory.trade.purchase;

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
 * Concurrency of the receive path. A PZ post / storno locks document -> batches -> order row; the order commands and
 * receive hold the order row only, so none of these races may end in a deadlock (a 500).
 */
@Tag("integration")
class PurchaseOrderConcurrencyIT extends PurchaseReceiveItBase {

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

    Callable<MockHttpServletResponse> posting(String doc, String prefix, int... quantities) throws Exception {
        String body = pzBody(doc, prefix, true, quantities);
        return () -> postPz(body, SUPERVISOR).andReturn().getResponse();
    }

    MockHttpServletResponse command(String order, String verb) throws Exception {
        return verb(order, verb).andReturn().getResponse();
    }

    /** Posting the next PZ while the previous one is reversed: both take the document, batches, then the order row. */
    @Test
    void postAndStornoOfTheSameOrderSerialiseWithoutDeadlock() throws Exception {
        String p = product("PC-1");
        for (int round = 0; round < 6; round++) {
            String order = sent(line(p, 10, "5.00"));
            String first = received(order);
            postAll(first, "A" + round + "-", 6);
            String second = received(order);

            List<MockHttpServletResponse> res = race(List.of(posting(second, "B" + round + "-", 4),
                    () -> storno(first, SUPERVISOR).andReturn().getResponse()));

            assertThat(res.get(0).getStatus()).as("post, round " + round).isEqualTo(200);
            assertThat(res.get(1).getStatus()).as("storno, round " + round).isEqualTo(204);
            assertThat(receivedBase(orderLines(order).getFirst())).isEqualTo(4);
            assertThat(orderStatus(order)).isEqualTo("PARTIALLY_RECEIVED");
            assertThat(jdbc.queryForObject("""
                    SELECT COALESCE(SUM(base_quantity), 0) FROM trade_line_facts
                    WHERE order_id = ?::uuid AND reversed_at IS NULL""", Integer.class, order)).isEqualTo(4);
        }
    }

    /**
     * Order commands against a post of the same order. Cancel is refused in PARTIALLY_RECEIVED; close is refused while
     * the draft exists and goes through once the post is committed; receive is refused while the draft exists, creates a
     * new draft after the post, and is refused for a closed order. Whatever the interleaving: no deadlock, no 5xx.
     */
    @Test
    void orderCommandsAgainstAPostingNeverDeadlock() throws Exception {
        String p = product("PC-2");
        for (int round = 0; round < 6; round++) {
            String order = sent(line(p, 10, "5.00"));
            postAll(received(order), "A" + round + "-", 3);
            String doc = received(order);

            List<MockHttpServletResponse> res = race(List.of(posting(doc, "B" + round + "-", 4),
                    () -> command(order, "cancel"), () -> command(order, "close"),
                    () -> receive(order, company, SUPERVISOR).andReturn().getResponse()));

            assertThat(res.get(0).getStatus()).as("post, round " + round).isEqualTo(200);
            assertThat(res.get(1).getStatus()).as("cancel").isEqualTo(409);
            assertThat(res.get(2).getStatus()).as("close").isIn(200, 409);
            assertThat(res.get(3).getStatus()).as("receive").isIn(201, 409);
            assertThat(res.get(2).getStatus() == 200 && res.get(3).getStatus() == 201)
                    .as("close and a new draft exclude each other").isFalse();
            assertThat(orderStatus(order)).isEqualTo(res.get(2).getStatus() == 200 ? "CLOSED" : "PARTIALLY_RECEIVED");
            assertThat(receivedBase(orderLines(order).getFirst())).isEqualTo(7);
        }
    }

    /** Receive against cancel of a SENT order: exactly one wins; never a draft PZ for a cancelled order. */
    @Test
    void receiveAndCancelOfASentOrderExcludeEachOther() throws Exception {
        String p = product("PC-3");
        for (int round = 0; round < 8; round++) {
            String order = sent(line(p, 10, "5.00"));

            List<MockHttpServletResponse> res = race(List.of(
                    () -> receive(order, company, SUPERVISOR).andReturn().getResponse(),
                    () -> command(order, "cancel")));

            int drafts = jdbc.queryForObject(
                    "SELECT count(*) FROM stock_documents WHERE purchase_order_id = ?::uuid AND status = 'DRAFT'",
                    Integer.class, order);
            if (res.get(0).getStatus() == 201) {
                assertThat(res.get(1).getStatus()).as("cancel, round " + round).isEqualTo(409);
                assertThat(orderStatus(order)).isEqualTo("SENT");
                assertThat(drafts).isEqualTo(1);
            } else {
                assertThat(res.get(0).getStatus()).as("receive, round " + round).isEqualTo(409);
                assertThat(res.get(1).getStatus()).as("cancel, round " + round).isEqualTo(200);
                assertThat(orderStatus(order)).isEqualTo("CANCELLED");
                assertThat(drafts).isZero();
            }
        }
    }
}
