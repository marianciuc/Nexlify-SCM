package com.marianciuc.nexifly.inventory.fulfilment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Packed handling unit identified by an SSCC (18 digits, GS1 AI 00). */
@Entity
@Table(name = "handling_units")
@Getter
@Setter
public class HandlingUnit {

    @Id
    private String sscc;
    @Column(name = "fulfilment_order_id")
    private UUID fulfilmentOrderId;
    /** EUR_PALLET | BOX. */
    private String type;
    private String contents;
    @Column(name = "weight_kg")
    private BigDecimal weightKg;
    @Column(name = "created_at")
    private Instant createdAt;
}
