package com.marianciuc.nexifly.analytics.projection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-6 §5.10: shipment events of kind DIRECT (a partner's own sales) are not projected: {@code apply} returns false
 * and nothing is written (the handler runs on a mock JDBC template, any fact row would show up).
 */
class DirectShipmentEventsIgnoredTest {

    final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    final ProjectionHandler handler = new ProjectionHandler(jdbc);
    final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void directShipmentEventsIgnored() {
        for (String type : List.of("ShipmentPlanned", "ShipmentPickedUp", "ShipmentDelivered",
                "ShipmentDeliveryFailed", "ShipmentCancelled")) {
            var env = mapper.readTree("""
                    {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z",
                     "producer":"logistic-service","aggregateType":"Shipment","aggregateId":"%s",
                     "tenantId":"00000000-0000-0000-0000-000000000030",
                     "payload":{"orderId":null,"shipmentId":"%s","kind":"DIRECT","carrierCompanyId":"00000000-0000-0000-0000-000000000030",
                                "carrierKind":"PARTNER","salesOrderId":"%s","salesOrderNumber":"ZS/2026/12/0001"}}"""
                    .formatted(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
            assertThat(handler.apply("logistics-events", env)).as(type).isFalse();
        }
        verifyNoInteractions(jdbc);
    }
}
