package com.marianciuc.nexifly.inventory.mixup;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.marianciuc.nexifly.inventory.documents.IssueRefusals;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Writes a refusal on a thread of its own, as a single autocommit statement: the posting that was refused has rolled
 * back, the record stays. The caller only enqueues, so it never takes a second connection while its own transaction still
 * holds one (a burst of refusals could otherwise exhaust the pool). The queue is bounded; when it is full the refusal is
 * dropped with a warning - a lost signal is cheaper than a blocked posting.
 */
@Slf4j
@Component
public class IssueRefusalLog implements IssueRefusals {

    private static final int QUEUE = 1000;

    private final JdbcTemplate jdbc;
    private final ThreadPoolExecutor writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE), r -> {
        Thread t = new Thread(r, "issue-refusal-log");
        t.setDaemon(true);
        return t;
    }, (r, e) -> log.warn("Issue refusal dropped: the recorder queue is full"));

    public IssueRefusalLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(UUID companyId, UUID warehouseId, UUID productId, String documentType, int requested,
                       int available) {
        writer.execute(() -> write(companyId, warehouseId, productId, documentType, requested, available));
    }

    void write(UUID companyId, UUID warehouseId, UUID productId, String documentType, int requested, int available) {
        try {
            jdbc.update("""
                    INSERT INTO issue_refusals (id, company_id, warehouse_id, product_id, document_type, requested,
                                                available, product_available)
                    VALUES (?, ?, ?, ?, ?, ?, ?, (SELECT coalesce(sum(b.on_hand - b.reserved - b.blocked), 0) FROM batches b
                                                  WHERE b.seller_company_id = ? AND b.offer_id = ? AND b.warehouse_id = ?))""",
                    UUID.randomUUID(), companyId, warehouseId, productId, documentType, requested, available, companyId,
                    productId, warehouseId);
        } catch (RuntimeException e) {
            log.warn("Issue refusal of product {} not written: {}", productId, e.getMessage());
        }
    }

    @PreDestroy
    void stop() throws InterruptedException {
        writer.shutdown();
        writer.awaitTermination(5, TimeUnit.SECONDS);
    }
}
