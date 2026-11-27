package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.notification.routing.DomainEvent;
import com.marianciuc.nexifly.notification.routing.ShipmentPartyLookup.Parties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

/** Projection shipment → trip, buyer, seller from ShipmentPlanned (for TransportDocumentIssued). */
class ShipmentPartiesServiceTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final ShipmentPartiesService service = new ShipmentPartiesService(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));
    final JsonMapper json = JsonMapper.builder().build();

    private DomainEvent event(String type, String payload) {
        return new DomainEvent(UUID.randomUUID(), "logistics-events", type, null, json.readTree(payload));
    }

    @Test
    void shipmentPlannedIsUpserted() {
        UUID shipment = UUID.randomUUID();
        UUID trip = UUID.randomUUID();
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        service.record(event("ShipmentPlanned", """
                {"shipmentId":"%s","shipmentNumber":"DST/1","tripId":"%s","buyerCompanyId":"%s","sellerCompanyId":"%s"}
                """.formatted(shipment, trip, buyer, seller)));
        verify(jdbc).update(contains("ON CONFLICT (shipment_id)"), eq(shipment), eq(trip), eq("DST/1"), eq(buyer),
                eq(seller), eq(Timestamp.from(NOW)));
    }

    @Test
    void otherEventsAndIncompletePayloadsAreIgnored() {
        service.record(event("ShipmentPickedUp", "{\"shipmentId\":\"%s\",\"tripId\":\"%s\"}"
                .formatted(UUID.randomUUID(), UUID.randomUUID())));
        service.record(event("ShipmentPlanned", "{\"shipmentId\":\"%s\"}".formatted(UUID.randomUUID())));
        service.record(event("ShipmentPlanned", "{\"tripId\":\"%s\"}".formatted(UUID.randomUUID())));
        verifyNoInteractions(jdbc);
        assertThat(service.byShipment(null)).isEmpty();
        assertThat(service.byTrip(null)).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lookupsQueryTheProjection() {
        UUID shipment = UUID.randomUUID();
        UUID trip = UUID.randomUUID();
        Parties p = new Parties(shipment, "DST/1", UUID.randomUUID(), UUID.randomUUID());
        when(jdbc.query(contains("WHERE shipment_id = ?"), any(RowMapper.class), eq(shipment))).thenReturn(List.of(p));
        when(jdbc.query(contains("WHERE trip_id = ?"), any(RowMapper.class), eq(trip))).thenReturn(List.of(p, p));
        assertThat(service.byShipment(shipment)).contains(p);
        assertThat(service.byTrip(trip)).hasSize(2);
    }
}
