package com.marianciuc.nexifly.integration.webhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** Outbound delivery: {@code PENDING → DELIVERED}; {@code PENDING → RETRYING → DELIVERED | DEAD} (spec 24 §4.1). */
@Entity
@Table(name = "webhook_deliveries")
@Getter
@Setter
public class WebhookDeliveryEn {

    public static final String PENDING = "PENDING";
    public static final String RETRYING = "RETRYING";
    public static final String DELIVERED = "DELIVERED";
    public static final String DEAD = "DEAD";

    @Id
    private UUID id;
    @Column(name = "webhook_id")
    private UUID webhookId;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "event_id")
    private UUID eventId;
    private String event;
    private String url;
    private String payload;
    private String status;
    private int attempt;
    @Column(name = "max_attempts")
    private int maxAttempts;
    private Integer code;
    @Column(name = "duration_ms")
    private Integer durationMs;
    @Column(name = "last_error")
    private String lastError;
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;
    @Column(name = "resend_of")
    private UUID resendOf;
    private boolean test;
    @Column(name = "created_at")
    private Instant createdAt;

    public boolean isOpen() {
        return PENDING.equals(status) || RETRYING.equals(status);
    }
}
