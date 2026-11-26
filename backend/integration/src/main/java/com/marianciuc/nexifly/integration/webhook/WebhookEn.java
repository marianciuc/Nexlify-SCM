package com.marianciuc.nexifly.integration.webhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "webhooks")
@Getter
@Setter
public class WebhookEn {

    public static final String ACTIVE = "ACTIVE";
    public static final String RETRYING = "RETRYING";
    public static final String DISABLED = "DISABLED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String name;
    private String url;
    /** Comma list of public webhook event names. */
    private String events;
    private String status;
    @Column(name = "secret_enc")
    private String secretEnc;
    @Column(name = "secret_mask")
    private String secretMask;
    @Column(name = "previous_secret_enc")
    private String previousSecretEnc;
    @Column(name = "previous_secret_expires_at")
    private Instant previousSecretExpiresAt;
    @Column(name = "consecutive_failures")
    private int consecutiveFailures;
    @Column(name = "last_delivery_at")
    private Instant lastDeliveryAt;
    @Column(name = "last_code")
    private Integer lastCode;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;

    public List<String> eventList() {
        return events == null || events.isBlank() ? List.of()
                : Arrays.stream(events.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
