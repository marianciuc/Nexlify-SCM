package com.marianciuc.nexifly.billing.subscription;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.AssignedIdEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One attempt to pay for a WS-0 plan; ACTIVE once the provider confirmed the payment and users activated the plan. */
@Entity
@Table(name = "subscription_checkouts")
@Getter
@Setter
@NoArgsConstructor
public class SubscriptionCheckout extends AssignedIdEntity<UUID> {

    public static final String PENDING = "PENDING";
    public static final String ACTIVE = "ACTIVE";
    public static final String PAST_DUE = "PAST_DUE";
    public static final String CANCELED = "CANCELED";
    public static final String FAILED = "FAILED";
    public static final String EXPIRED = "EXPIRED";

    @Id
    private UUID id;
    @Column(name = "company_id")
    private UUID companyId;
    private String plan;
    /** Comma-separated module codes. */
    private String modules = "";
    private BigDecimal amount;
    private String status = PENDING;
    private String gateway;
    @Column(name = "session_id")
    private String sessionId;
    @Column(name = "provider_subscription_id")
    private String providerSubscriptionId;
    @Column(name = "checkout_url")
    private String checkoutUrl;
    @Column(name = "payer_email")
    private String payerEmail = "";
    @Column(name = "failure_code")
    private String failureCode;
    @Column(name = "created_by")
    private UUID createdBy;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "expires_at")
    private Instant expiresAt;
    @Column(name = "activated_at")
    private Instant activatedAt;
    @Column(name = "period_end")
    private Instant periodEnd;
    @Version
    private long version;

    public boolean open() {
        return PENDING.equals(status);
    }
}
