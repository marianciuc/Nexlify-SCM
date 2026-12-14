package com.marianciuc.nexifly.inventory.stock;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "reservation_lines")
@Getter
@Setter
public class ReservationLine {

    @Id
    private UUID id = UUID.randomUUID();
    @Column(name = "reservation_id")
    private UUID reservationId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "batch_id")
    private UUID batchId;
    @Column(name = "warehouse_id")
    private UUID warehouseId;
    private int qty;
    @Column(name = "consumed_qty")
    private int consumedQty;

    public int open() {
        return qty - consumedQty;
    }
}
