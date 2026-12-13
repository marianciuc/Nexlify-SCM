package com.marianciuc.nexifly.notification.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.notification.routing.DomainEvent;
import com.marianciuc.nexifly.notification.routing.ShipmentPartyLookup;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/**
 * Local projection {@code shipment_parties} (shipment → trip, buyer, seller) from {@code ShipmentPlanned} of
 * {@code logistics-events}, so that {@code TransportDocumentIssued} (only trip/shipment ids) reaches the parties of
 * the shipment (note 12 §2). Upsert: a re-planned shipment moves to its new trip.
 */
@Service
public class ShipmentPartiesService implements ShipmentPartyLookup {

    private static final RowMapper<Parties> ROW = (rs, i) -> new Parties(rs.getObject("shipment_id", UUID.class),
            rs.getString("shipment_number"), rs.getObject("buyer_company_id", UUID.class),
            rs.getObject("seller_company_id", UUID.class));

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ShipmentPartiesService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** {@code ShipmentPlanned{shipmentId, shipmentNumber, tripId, buyerCompanyId, sellerCompanyId}}; others ignored. */
    public void record(DomainEvent e) {
        if (!"ShipmentPlanned".equals(e.eventType())) {
            return;
        }
        if ("DIRECT".equals(e.text("kind"))) {
            return; // a partner's own sale has no marketplace party (WS-6 §5.10)
        }
        UUID shipmentId = e.uuid("shipmentId");
        UUID tripId = e.uuid("tripId");
        if (shipmentId == null || tripId == null) {
            return;
        }
        jdbc.update("""
                INSERT INTO shipment_parties (shipment_id, trip_id, shipment_number, buyer_company_id,
                                              seller_company_id, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (shipment_id) DO UPDATE SET
                    trip_id           = EXCLUDED.trip_id,
                    shipment_number   = COALESCE(EXCLUDED.shipment_number, shipment_parties.shipment_number),
                    buyer_company_id  = COALESCE(EXCLUDED.buyer_company_id, shipment_parties.buyer_company_id),
                    seller_company_id = COALESCE(EXCLUDED.seller_company_id, shipment_parties.seller_company_id),
                    updated_at        = EXCLUDED.updated_at
                """, shipmentId, tripId, e.text("shipmentNumber"), e.uuid("buyerCompanyId"),
                e.uuid("sellerCompanyId"), Timestamp.from(clock.instant()));
    }

    @Override
    public Optional<Parties> byShipment(UUID shipmentId) {
        if (shipmentId == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT * FROM shipment_parties WHERE shipment_id = ?", ROW, shipmentId).stream().findFirst();
    }

    @Override
    public List<Parties> byTrip(UUID tripId) {
        if (tripId == null) {
            return List.of();
        }
        return jdbc.query("SELECT * FROM shipment_parties WHERE trip_id = ? ORDER BY shipment_number", ROW, tripId);
    }
}
