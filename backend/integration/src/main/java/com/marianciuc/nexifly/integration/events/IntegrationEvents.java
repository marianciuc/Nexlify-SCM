package com.marianciuc.nexifly.integration.events;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The only topic integration writes: {@code integration-events} (note 06 §4.6, ADR-016). Everything else the
 * outside world changes reaches the domains through their public APIs.
 */
@Component
public class IntegrationEvents {

    public static final String TOPIC = "integration-events";
    private final OutboxWriter outbox;

    public IntegrationEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    public void importJobCompleted(long jobId, UUID companyId, String kind, int rowsOk, int rowsFailed) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("jobId", String.valueOf(jobId));
        p.put("companyId", companyId);
        p.put("type", kind);
        p.put("rowsOk", rowsOk);
        p.put("rowsFailed", rowsFailed);
        outbox.write("ImportJob", jobUuid(jobId), TOPIC, "ImportJobCompleted", 1, companyId, p);
    }

    public void importJobFailed(long jobId, UUID companyId, String reasonCode, String details) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("jobId", String.valueOf(jobId));
        p.put("companyId", companyId);
        p.put("reasonCode", reasonCode);
        p.put("details", details);
        outbox.write("ImportJob", jobUuid(jobId), TOPIC, "ImportJobFailed", 1, companyId, p);
    }

    public void outboundDeliveryFailed(UUID webhookId, UUID companyId, UUID eventId, int attempts, Integer lastStatus) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("subscriptionId", webhookId);
        p.put("companyId", companyId);
        p.put("eventId", eventId);
        p.put("attempts", attempts);
        p.put("lastStatus", lastStatus);
        outbox.write("WebhookSubscription", webhookId, TOPIC, "OutboundDeliveryFailed", 1, companyId, p);
    }

    /**
     * {@code RegistryCheckCompleted} (note 37 §8): key = companyId; consumed only by users (the records carry the
     * representatives' names from public registries - personal data, never forwarded to analytics).
     */
    public void registryCheckCompleted(com.marianciuc.nexifly.integration.registry.RegistryCheckEn c,
                                       java.util.List<com.marianciuc.nexifly.integration.registry.RegistryResult> results) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("checkId", c.getId());
        p.put("caseId", c.getCaseId());
        p.put("companyId", c.getCompanyId());
        p.put("purpose", c.getPurpose());
        p.put("mode", c.getMode());
        p.put("status", c.getStatus());
        p.put("completedAt", c.getCompletedAt());
        p.put("results", results);
        outbox.write("RegistryCheck", c.getCompanyId(), TOPIC, "RegistryCheckCompleted", 1, c.getCompanyId(), p);
    }

    /** Stable UUID aggregate id for a numeric job id (outbox requires UUIDs; key keeps per-job ordering). */
    static UUID jobUuid(long jobId) {
        return UUID.nameUUIDFromBytes(("import-job:" + jobId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
