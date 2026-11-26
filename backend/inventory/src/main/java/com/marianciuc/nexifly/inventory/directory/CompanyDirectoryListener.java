package com.marianciuc.nexifly.inventory.directory;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Local company directory from {@code user-events} (producer: users): sellers → {@code seller_profiles} (shown on
 * offers; blocked sellers disappear from the buyer catalog), buyers → {@code pricing_buyers} (contract buyer lookup).
 * Idempotent per eventId; upserts keep seeded names when the event has none (payload today: companyId,
 * capabilities, taxId [+ name, city when users adds them]).
 */
@Component
public class CompanyDirectoryListener {

    static final String GROUP = "inventory-directory";
    private static final Logger log = LoggerFactory.getLogger(CompanyDirectoryListener.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Envelope(UUID eventId, String eventType, JsonNode payload) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CompanyPayload(UUID companyId, List<String> capabilities, String taxId, String name, String city) {
    }

    private final IdempotentConsumer idempotent;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public CompanyDirectoryListener(IdempotentConsumer idempotent, JdbcTemplate jdbc, Clock clock) {
        this.idempotent = idempotent;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @KafkaListener(topics = "user-events", groupId = GROUP)
    public void onMessage(String message) {
        Envelope env;
        try {
            env = JsonText.mapper().readValue(message, Envelope.class);
        } catch (RuntimeException e) {
            log.warn("Skipping unparseable user event: {}", e.getMessage());
            return;
        }
        if (env.eventId() == null || env.eventType() == null || env.payload() == null) {
            return;
        }
        switch (env.eventType()) {
            case "CompanyRegistered", "CompanyVerified", "CompanyBlocked", "CompanyUnblocked" -> {
                CompanyPayload p = JsonText.mapper().treeToValue(env.payload(), CompanyPayload.class);
                if (p.companyId() != null) {
                    idempotent.runOnce(env.eventId(), GROUP, () -> apply(env.eventType(), p));
                }
            }
            default -> log.debug("Ignoring {} on user-events", env.eventType());
        }
    }

    void apply(String type, CompanyPayload p) {
        List<String> caps = p.capabilities() == null ? List.of() : p.capabilities();
        String fallbackName = p.taxId() == null || p.taxId().isBlank() ? "Firma " + p.companyId().toString().substring(0, 8)
                : "Firma NIP " + p.taxId();
        Timestamp now = Timestamp.from(clock.instant());
        if (caps.contains("SELL")) {
            jdbc.update("""
                    INSERT INTO seller_profiles (company_id, name, city, nip, verified, blocked, capabilities, updated_at)
                    VALUES (?, ?, COALESCE(?, ''), COALESCE(?, ''), ?, ?, ?, ?)
                    ON CONFLICT (company_id) DO UPDATE SET
                        name = COALESCE(?, seller_profiles.name),
                        city = COALESCE(?, seller_profiles.city),
                        nip = COALESCE(?, seller_profiles.nip),
                        capabilities = EXCLUDED.capabilities,
                        updated_at = EXCLUDED.updated_at
                    """, p.companyId(), p.name() != null ? p.name() : fallbackName, p.city(), p.taxId(),
                    "CompanyVerified".equals(type), "CompanyBlocked".equals(type), String.join(",", caps), now,
                    p.name(), p.city(), p.taxId());
            switch (type) {
                case "CompanyVerified" -> jdbc.update("UPDATE seller_profiles SET verified = TRUE WHERE company_id = ?", p.companyId());
                case "CompanyBlocked" -> jdbc.update("UPDATE seller_profiles SET blocked = TRUE WHERE company_id = ?", p.companyId());
                case "CompanyUnblocked" -> jdbc.update("UPDATE seller_profiles SET blocked = FALSE WHERE company_id = ?", p.companyId());
                default -> {
                }
            }
        }
        if (caps.contains("BUY")) {
            jdbc.update("""
                    INSERT INTO pricing_buyers (company_id, name) VALUES (?, ?)
                    ON CONFLICT (company_id) DO UPDATE SET name = COALESCE(?, pricing_buyers.name)
                    """, p.companyId(), p.name() != null ? p.name() : fallbackName, p.name());
        }
        log.info("{} applied to company directory: {}", type, p.companyId());
    }
}
