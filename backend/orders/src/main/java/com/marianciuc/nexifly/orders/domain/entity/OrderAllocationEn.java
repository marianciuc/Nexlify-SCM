package com.marianciuc.nexifly.orders.domain.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** FEFO allocation reported by inventory in {@code StockReserved}; drives CreateShipments pickups. */
@Entity
@Table(name = "order_allocations")
@Getter
@Setter
@NoArgsConstructor
public class OrderAllocationEn {
    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private OrderEn order;
    private String warehouseId;
    private String offerId;
    private String batchNumber;
    private BigDecimal quantity;
    private LocalDate expiryDate;
}
