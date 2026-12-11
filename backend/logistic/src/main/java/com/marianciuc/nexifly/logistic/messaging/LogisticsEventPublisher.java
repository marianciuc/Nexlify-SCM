package com.marianciuc.nexifly.logistic.messaging;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.config.LogisticsConfig;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import org.springframework.stereotype.Component;

/**
 * Writes {@code logistics-events} through the commons outbox in the caller's transaction (note 06 §4.5,
 * docs/contracts/events/logistics-commands.md). Order-related events use aggregate {@code Order}/orderId so that
 * Kafka keeps per-order ordering; the envelope tenant is the carrier (platform) company.
 */
@Component
public class LogisticsEventPublisher {

    private final OutboxWriter outbox;
    private final UUID carrier;

    public LogisticsEventPublisher(OutboxWriter outbox, LogisticsProperties props) {
        this.outbox = outbox;
        this.carrier = CarrierScope.platformSystem(props).carrierId();
    }

    public void publish(String eventType, String aggregateType, UUID aggregateId, Map<String, Object> payload) {
        outbox.write(aggregateType, aggregateId, LogisticsConfig.EVENTS_TOPIC, eventType, 1, carrier, payload);
    }

    /** Shipment event with the common fields every consumer (orders, notification, analytics) reads. */
    public void shipmentEvent(String eventType, ShipmentEn s, Map<String, Object> extra) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", s.getOrderId());
        payload.put("orderNumber", s.getOrderNumber());
        payload.put("shipmentId", s.getId());
        payload.put("shipmentNumber", s.getNumber());
        payload.put("kind", s.getKind().name());
        if (s.getKind() == ShipmentKind.TRANSFER) {
            payload.put("transferId", s.getId());
        }
        payload.put("warehouseId", s.getWarehouseId());
        payload.put("buyerCompanyId", s.getBuyerCompanyId());
        payload.put("sellerCompanyId", s.getSellerCompanyId());
        payload.putAll(extra);
        boolean order = s.getOrderId() != null && s.getKind() == ShipmentKind.ORDER;
        publish(eventType, order ? "Order" : "Shipment", order ? s.getOrderId() : s.getId(), payload);
    }

    public static Money money(BigDecimal amount) {
        return amount == null ? null : Money.of(amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), Money.PLN);
    }

    /** Planning runs have numeric ids; the envelope needs a UUID aggregate id. */
    public static UUID runAggregateId(long runId) {
        return UUID.nameUUIDFromBytes(("planning-run-" + runId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
