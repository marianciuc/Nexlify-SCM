package com.marianciuc.nexifly.users.auth;

import java.util.UUID;

import com.marianciuc.nexifly.users.support.UserEvents;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drives {@link KeycloakSync} from the events every identity change already emits through the outbox
 * ({@code user-events}): {@code UserInvited}, {@code UserRolesChanged} (roles, (de)activation) → that user;
 * {@code CompanyVerified}, {@code CompanyBlocked}, {@code CompanyUnblocked} → every user of the company. A failure
 * is thrown, so the commons Kafka error handler retries (1 s → 2 s → 4 s) and finally parks the event in
 * {@code user-events.DLT} with an ERROR log - Keycloak is never left stale silently.
 */
@Component
public class KeycloakSyncListener {

    public static final String GROUP = "users-keycloak-sync";
    private static final Logger log = LoggerFactory.getLogger(KeycloakSyncListener.class);

    private final KeycloakSync sync;
    private final JsonMapper json;

    public KeycloakSyncListener(KeycloakSync sync, JsonMapper json) {
        this.sync = sync;
        this.json = json;
    }

    @KafkaListener(topics = UserEvents.TOPIC, groupId = GROUP,
            autoStartup = "${nexlify.users.keycloak.sync-listener-enabled:true}")
    public void onUserEvent(ConsumerRecord<String, String> record) {
        handle(record.value());
    }

    /** @return true when the event triggered a sync */
    public boolean handle(String value) {
        JsonNode envelope = json.readTree(value);
        String type = envelope.path("eventType").asString();
        JsonNode payload = envelope.path("payload");
        try {
            switch (type) {
                case "UserInvited", "UserRolesChanged" -> sync.syncUser(UUID.fromString(payload.path("userId").asString()));
                // CompanyEntitlementsChanged: the MARKET module gates BUY/SELL in the claims
                case "CompanyVerified", "CompanyBlocked", "CompanyUnblocked", "CompanyEntitlementsChanged" ->
                        sync.syncCompany(UUID.fromString(payload.path("companyId").asString()));
                default -> {
                    return false;
                }
            }
        } catch (RuntimeException e) {
            log.error("Keycloak sync of {} {} failed (will be retried, then DLT): {}", type,
                    envelope.path("aggregateId").asString(), e.toString());
            throw e;
        }
        return true;
    }
}
