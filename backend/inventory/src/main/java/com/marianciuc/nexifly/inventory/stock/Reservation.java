package com.marianciuc.nexifly.inventory.stock;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/** Stock reservation of one order at one seller (soft ACTIVE → hard CONFIRMED → CONSUMED, or RELEASED/EXPIRED). */
@Entity
@Table(name = "reservations")
@Getter
@Setter
public class Reservation {

    public enum Status { ACTIVE, CONFIRMED, CONSUMED, RELEASED, EXPIRED }

    @Id
    private UUID id;
    @Column(name = "order_id")
    private UUID orderId;
    @Column(name = "seller_company_id")
    private UUID sellerCompanyId;
    @Enumerated(EnumType.STRING)
    private Status status;
    @Column(name = "expires_at")
    private Instant expiresAt;
    @Column(name = "order_number")
    private String orderNumber;
    @Column(name = "buyer_company_id")
    private UUID buyerCompanyId;
    @Column(name = "release_reason")
    private String releaseReason;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "updated_at")
    private Instant updatedAt;
    @Version
    private long version;

    public boolean holdsStock() {
        return status == Status.ACTIVE || status == Status.CONFIRMED;
    }
}
