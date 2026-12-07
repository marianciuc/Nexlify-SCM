package com.marianciuc.nexifly.billing.settlement;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * One transaction-scoped advisory lock per company for every money write (spec §5.12). Always taken first: company,
 * then invoice locks, then rows; released on commit or rollback.
 */
@Component
@RequiredArgsConstructor
public class SettlementLock {

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID companyId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('settlement:' || ?, 0))", rs -> null,
                companyId.toString());
    }
}
