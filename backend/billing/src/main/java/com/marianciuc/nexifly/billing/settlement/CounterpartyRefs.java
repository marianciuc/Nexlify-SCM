package com.marianciuc.nexifly.billing.settlement;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Counterparty snapshots of settlements (V7 {@code counterparty_snapshots}). {@link #resolve} asks inventory and
 * refreshes the snapshot in a short transaction of its own, so the row survives a rollback of the caller;
 * <b>callers invoke it before {@code SettlementLock.lock}</b> (no HTTP under the company lock). The refresh is one
 * {@code INSERT ... ON CONFLICT DO UPDATE ... WHERE older-or-equal}: safe for a second refresh, for two concurrent
 * first ones, and an older response never overwrites a newer row.
 */
@Slf4j
@Component
public class CounterpartyRefs {

    /** A snapshot and whether it was just confirmed by inventory ({@code fresh}) or is the last known one. */
    public record CounterpartyRef(CounterpartySnapshot snapshot, boolean fresh) {
    }

    private final InventoryRefsClient client;
    private final CounterpartySnapshotRepository snapshots;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TransactionTemplate ownTransaction;

    public CounterpartyRefs(InventoryRefsClient client, CounterpartySnapshotRepository snapshots, JdbcTemplate jdbc,
                            Clock clock, PlatformTransactionManager transactions) {
        this.client = client;
        this.snapshots = snapshots;
        this.jdbc = jdbc;
        this.clock = clock;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Asks inventory (no transaction of its own is open during the call) and refreshes the snapshot in a short
     * {@code REQUIRES_NEW} transaction, so the row survives a rollback of the caller. Empty when inventory has no such
     * counterparty. When inventory is down the last snapshot is returned with {@code fresh = false} (warn log);
     * without one the 503 {@code DEPENDENCY_UNAVAILABLE} propagates. A stale snapshot is never proof of the current
     * status: callers refuse an archived counterparty only on {@code fresh} data.
     */
    public Optional<CounterpartyRef> resolve(UUID companyId, UUID counterpartyId) {
        Optional<CounterpartyData> data;
        try {
            data = client.counterparty(companyId, counterpartyId);
        } catch (DomainException e) {
            if (!ErrorCodes.DEPENDENCY_UNAVAILABLE.equals(e.getCode())) {
                throw e;
            }
            Optional<CounterpartySnapshot> last = cached(companyId, counterpartyId);
            if (last.isEmpty()) {
                throw e;
            }
            log.warn("inventory unavailable, using the snapshot of counterparty {} of company {} from {}",
                    counterpartyId, companyId, last.get().getRefreshedAt());
            return Optional.of(new CounterpartyRef(last.get(), false));
        }
        if (data.isEmpty()) {
            return Optional.empty();
        }
        Instant at = clock.instant();
        CounterpartySnapshot stored = ownTransaction.execute(status -> {
            upsert(companyId, counterpartyId, data.get(), at);
            return snapshots.findById(new CounterpartySnapshot.Key(companyId, counterpartyId)).orElseThrow();
        });
        return Optional.of(new CounterpartyRef(stored, true));
    }

    /** The stored snapshot, no HTTP. */
    @Transactional(readOnly = true)
    public Optional<CounterpartySnapshot> cached(UUID companyId, UUID counterpartyId) {
        return snapshots.findById(new CounterpartySnapshot.Key(companyId, counterpartyId));
    }

    /** {@code "{street}, {postalCode} {city}"} without the blank parts (empty string when all are blank). */
    public static String address(CounterpartySnapshot s) {
        String place = (blankToEmpty(s.getPostalCode()) + " " + blankToEmpty(s.getCity())).trim();
        String street = blankToEmpty(s.getStreet());
        if (street.isEmpty()) {
            return place;
        }
        return place.isEmpty() ? street : street + ", " + place;
    }

    private void upsert(UUID companyId, UUID counterpartyId, CounterpartyData d, Instant at) {
        jdbc.update("""
                INSERT INTO counterparty_snapshots (company_id, counterparty_id, name, nip, street, postal_code, city,
                                                    country, is_customer, is_supplier, status, payment_term_days,
                                                    refreshed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id, counterparty_id) DO UPDATE SET
                    name = EXCLUDED.name, nip = EXCLUDED.nip, street = EXCLUDED.street,
                    postal_code = EXCLUDED.postal_code, city = EXCLUDED.city, country = EXCLUDED.country,
                    is_customer = EXCLUDED.is_customer, is_supplier = EXCLUDED.is_supplier,
                    status = EXCLUDED.status, payment_term_days = EXCLUDED.payment_term_days,
                    refreshed_at = EXCLUDED.refreshed_at
                WHERE counterparty_snapshots.refreshed_at <= EXCLUDED.refreshed_at""",
                companyId, counterpartyId, d.name(), d.nip(), d.street(), d.postalCode(), d.city(), d.country(),
                d.isCustomer(), d.isSupplier(), d.status(), d.paymentTermDays(),
                OffsetDateTime.ofInstant(at, ZoneOffset.UTC));
    }

    private static String blankToEmpty(String s) {
        return s == null ? "" : s.strip();
    }
}
