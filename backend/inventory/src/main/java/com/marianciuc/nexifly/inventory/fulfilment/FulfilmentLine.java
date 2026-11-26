package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Pick line = one reservation line (offer, batch from the FEFO allocation, quantity). */
@Entity
@Table(name = "fulfilment_lines")
@Getter
@Setter
public class FulfilmentLine {

    @Id
    private UUID id = UUID.randomUUID();
    @Column(name = "fulfilment_order_id")
    private UUID fulfilmentOrderId;
    private int seq;
    @Column(name = "reservation_line_id")
    private UUID reservationLineId;
    @Column(name = "offer_id")
    private UUID offerId;
    @Column(name = "batch_id")
    private UUID batchId;
    private int quantity;
    private int picked;
    /** Units already packed into handling units. */
    private int packed;
    private boolean fefo = true;
    @Column(name = "deviation_reason")
    private String deviationReason;

    public String status() {
        if (picked <= 0) {
            return "PENDING";
        }
        return picked >= quantity ? "PICKED" : "PARTIAL";
    }
}
