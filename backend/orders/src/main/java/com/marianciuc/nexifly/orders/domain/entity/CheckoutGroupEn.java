package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One checkout click (Idempotency-Key) → N orders, one per seller. */
@Entity
@Table(name = "checkout_groups")
@Getter
@Setter
@NoArgsConstructor
public class CheckoutGroupEn {
    @Id
    private UUID id;
    private UUID buyerCompanyId;
    private UUID createdByUserId;
    private String idempotencyKey;
    private String requestHash;
    private Instant createdAt;
}
