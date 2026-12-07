package com.marianciuc.nexifly.billing.direct;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises invoicing of one sales order (spec §11.4): a transaction-scoped PostgreSQL advisory lock keyed by the
 * order id, released on commit or rollback. Two users clicking at once never invoice one quantity twice.
 */
@Component
@RequiredArgsConstructor
public class OrderLock {

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID salesOrderId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('direct-invoice:' || ?, 0))",
                rs -> null, salesOrderId.toString());
    }
}
