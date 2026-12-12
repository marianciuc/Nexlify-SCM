package com.marianciuc.nexifly.logistic.carrier;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counts of one carrier's rows (plain SQL: slice {@code carrier} depends on nothing but itself, config and commons).
 * {@code openTrips}: APPROVED and IN_PROGRESS; {@code openShipments}: every shipment not yet delivered, failed or
 * cancelled (AWAITING_READINESS, READY_FOR_PLANNING, PLANNED, PICKED_UP): once the module gate closes they could not
 * be served any more.
 */
@Service
public class TransportUsageQuery {

    /** @param activeVehicles vehicles that are not RETIRED */
    public record TransportUsage(long activeVehicles, long openTrips, long openShipments) {
    }

    private final JdbcTemplate jdbc;

    public TransportUsageQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public TransportUsage usage(UUID carrierId) {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM vehicles WHERE carrier_company_id = ? AND status <> 'RETIRED'),
                       (SELECT count(*) FROM trips WHERE carrier_company_id = ? AND status IN ('APPROVED', 'IN_PROGRESS')),
                       (SELECT count(*) FROM shipments WHERE carrier_company_id = ? AND status IN ('AWAITING_READINESS', 'READY_FOR_PLANNING', 'PLANNED', 'PICKED_UP'))
                """, (rs, n) -> new TransportUsage(rs.getLong(1), rs.getLong(2), rs.getLong(3)),
                carrierId, carrierId, carrierId);
    }
}
