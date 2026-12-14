package com.marianciuc.nexifly.billing.connect;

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

/** A seller company's connected (Express) account at the payment provider (WS-8, {@code connected_accounts}). */
@Entity
@Table(name = "connected_accounts")
@Getter
@Setter
@NoArgsConstructor
public class SellerAccount extends AssignedIdEntity<UUID> {

    @Id
    @Column(name = "company_id")
    private UUID companyId;
    private String gateway;
    @Column(name = "account_id")
    private String accountId;
    @Column(name = "details_submitted")
    private boolean detailsSubmitted;
    @Column(name = "charges_enabled")
    private boolean chargesEnabled;
    @Column(name = "payouts_enabled")
    private boolean payoutsEnabled;
    @Column(name = "transfers_enabled")
    private boolean transfersEnabled;
    /** Comma-separated {@code requirements.currently_due}. */
    @Column(name = "requirements_due")
    private String requirementsDue = "";
    @Column(name = "disabled_reason")
    private String disabledReason;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    @Override
    public UUID getId() {
        return companyId;
    }

    /** Transfers can be sent: the transfers capability is active. */
    public boolean ready() {
        return transfersEnabled;
    }
}
