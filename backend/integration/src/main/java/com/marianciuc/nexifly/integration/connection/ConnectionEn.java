package com.marianciuc.nexifly.integration.connection;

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
@Table(name = "connections")
@Getter
@Setter
public class ConnectionEn {

    public static final String ACTIVE = "ACTIVE";
    public static final String REVOKED = "REVOKED";

    @Id
    private UUID id;
    @Column(name = "company_id", nullable = false)
    private UUID companyId;
    private String name;
    private String type;
    /** Comma list of IntegrationScope values. */
    private String scopes;
    private String capabilities;
    @Column(name = "key_hash")
    private String keyHash;
    @Column(name = "key_mask")
    private String keyMask;
    private String status;
    @Column(name = "rate_limit_per_minute")
    private int rateLimitPerMinute;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "created_by_user_id")
    private UUID createdByUserId;
    @Column(name = "last_used_at")
    private Instant lastUsedAt;
    @Column(name = "revoked_at")
    private Instant revokedAt;
    /** WS-0b: SHA-256 of the key replaced by a rotation, valid until {@link #previousKeyExpiresAt}. */
    @Column(name = "previous_key_hash")
    private String previousKeyHash;
    @Column(name = "previous_key_expires_at")
    private Instant previousKeyExpiresAt;
    @Column(name = "rotated_at")
    private Instant rotatedAt;

    public List<String> scopeList() {
        return split(scopes);
    }

    public List<String> capabilityList() {
        return split(capabilities);
    }

    /** The previous key still works (rotation grace period not over). */
    public boolean previousKeyValidAt(Instant now) {
        return previousKeyHash != null && previousKeyExpiresAt != null && previousKeyExpiresAt.isAfter(now);
    }

    public boolean isActive() {
        return ACTIVE.equals(status);
    }

    static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
