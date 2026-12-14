package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A provider payout of a connected account to the seller's bank (Connect webhook {@code payout.*}). */
@Entity
@Table(name = "seller_payouts")
@Getter
@Setter
@NoArgsConstructor
public class SellerPayout {

    @Id
    @Column(name = "provider_payout_id")
    private String providerPayoutId;
    @Column(name = "company_id")
    private UUID companyId;
    @Column(name = "account_id")
    private String accountId;
    private BigDecimal amount;
    private String currency = "PLN";
    private String status;
    @Column(name = "arrival_date")
    private LocalDate arrivalDate;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
}
