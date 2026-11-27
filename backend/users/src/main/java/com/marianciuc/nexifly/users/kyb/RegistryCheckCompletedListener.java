package com.marianciuc.nexifly.users.kyb;

import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code integration-events / RegistryCheckCompleted} (note 37 §4, §8): verification cases are scored,
 * monitoring runs compared with their baseline. Idempotent per eventId (T-KYB-08); the correlation id of the
 * originating request is restored into the MDC so the whole round trip can be followed in the logs.
 */
@Component
public class RegistryCheckCompletedListener {

    public static final String TOPIC = "integration-events";
    public static final String GROUP = "users-registry-checks";
    private static final Logger log = LoggerFactory.getLogger(RegistryCheckCompletedListener.class);

    private final IdempotentConsumer idempotent;
    private final KybService kyb;
    private final KybMonitoring monitoring;
    private final JsonMapper json;

    public RegistryCheckCompletedListener(IdempotentConsumer idempotent, KybService kyb, KybMonitoring monitoring,
                                          JsonMapper json) {
        this.idempotent = idempotent;
        this.kyb = kyb;
        this.monitoring = monitoring;
        this.json = json;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP, properties = "auto.offset.reset=earliest",
            autoStartup = "${nexlify.users.kyb.registry-listener-enabled:true}")
    public void onIntegrationEvent(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** @return true when the event was a registry result that this call applied */
    public boolean handle(String value) {
        JsonNode envelope = json.readTree(value);
        if (!"RegistryCheckCompleted".equals(envelope.path("eventType").asString())) {
            return false;
        }
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        RegistryApi.CheckCompleted payload = json.treeToValue(envelope.path("payload"), RegistryApi.CheckCompleted.class);
        String previous = MDC.get(CorrelationId.MDC_KEY);
        String correlation = envelope.path("correlationId").asString(null);
        if (correlation != null) {
            MDC.put(CorrelationId.MDC_KEY, correlation);
        }
        try {
            boolean[] applied = {false};
            boolean first = idempotent.runOnce(eventId, GROUP, () -> {
                log.info("RegistryCheckCompleted {} from integration: check {} case {} ({}, {}, correlationId {})",
                        eventId, payload.checkId(), payload.caseId(), payload.mode(), payload.status(), correlation);
                applied[0] = "MONITORING".equals(payload.purpose())
                        ? monitoring.applyMonitoringResults(payload)
                        : kyb.applyRegistryResults(payload) || monitoring.applyMonitoringResults(payload);
            });
            if (!first) {
                log.info("RegistryCheckCompleted {} already processed, skipped", eventId);
            }
            return first && applied[0];
        } finally {
            if (previous == null) {
                MDC.remove(CorrelationId.MDC_KEY);
            } else {
                MDC.put(CorrelationId.MDC_KEY, previous);
            }
        }
    }
}
