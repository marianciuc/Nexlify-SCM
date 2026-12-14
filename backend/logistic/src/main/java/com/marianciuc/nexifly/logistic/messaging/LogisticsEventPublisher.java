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
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Writes {@code logistics-events} through the commons outbox in the caller's transaction (note 06 §4.5,
 * docs/contracts/events/logistics-commands.md). Order-related events use aggregate {@code Order}/orderId so that
 * Kafka keeps per-order ordering; the envelope tenant is the carrier (platform) company.
 */
@Slf4j
@Component
public class LogisticsEventPublisher {

    private final OutboxWriter outbox;
    private final UUID carrier;
    private final LogisticsProperties props;

    public LogisticsEventPublisher(OutboxWriter outbox, LogisticsProperties props) {
        this.outbox = outbox;
        this.props = props;
        this.carrier = CarrierScope.platformSystem(props).carrierId();
    }

    /**
     * Writes one event. The envelope tenant is the carrier: the payload's {@code carrierCompanyId} when the caller set
     * it (shipment, trip, run, document events), otherwise the platform carrier (dock slots). {@code carrierKind} is
     * derived and added here so every producer states it the same way.
     */
    public void publish(String eventType, String aggregateType, UUID aggregateId, Map<String, Object> payload) {
        UUID tenant = payload.get("carrierCompanyId") instanceof UUID id ? id : carrier;
        if (!(payload.get("carrierCompanyId") instanceof UUID)) {
            // Never throw here: it would roll back the business transaction. The platform default stays, loudly.
            log.warn("Event {} published without carrierCompanyId: envelope tenant defaults to the platform", eventType);
        }
        Map<String, Object> body = payload;
        if (payload.containsKey("carrierCompanyId")) {
            body = new LinkedHashMap<>(payload);
            body.put("carrierCompanyId", tenant);
            body.put("carrierKind", CarrierScope.ofCarrier(tenant, props).kind().name());
        }
        outbox.write(aggregateType, aggregateId, LogisticsConfig.EVENTS_TOPIC, eventType, 1, tenant, body);
    }

    /** Shipment event with the common fields every consumer (orders, notification, analytics) reads. */
    public void shipmentEvent(String eventType, ShipmentEn s, Map<String, Object> extra) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", s.getOrderId());
        payload.put("orderNumber", s.getOrderNumber());
        payload.put("shipmentId", s.getId());
        payload.put("shipmentNumber", s.getNumber());
        payload.put("kind", s.getKind().name());
        payload.put("carrierCompanyId", s.getCarrierCompanyId() == null ? carrier : s.getCarrierCompanyId());
        if (s.getKind() == ShipmentKind.TRANSFER) {
            payload.put("transferId", s.getId());
        }
        payload.put("warehouseId", s.getWarehouseId());
        payload.put("buyerCompanyId", s.getBuyerCompanyId());
        payload.put("sellerCompanyId", s.getSellerCompanyId());
        if (s.getKind() == ShipmentKind.DIRECT) {
            payload.put("salesOrderId", s.getSalesOrderId());
            payload.put("salesOrderNumber", s.getSalesOrderNumber());
        }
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
