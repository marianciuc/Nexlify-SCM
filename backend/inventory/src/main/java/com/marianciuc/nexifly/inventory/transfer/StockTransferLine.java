package com.marianciuc.nexifly.inventory.transfer;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One source batch of a transfer (FEFO split). */
@Entity
@Table(name = "stock_transfer_lines")
@Getter
@Setter
public class StockTransferLine {

    @Id
    private UUID id = UUID.randomUUID();
    @Column(name = "transfer_id")
    private UUID transferId;
    private int seq;
    @Column(name = "source_batch_id")
    private UUID sourceBatchId;
    private int qty;
    @Column(name = "received_qty")
    private Integer receivedQty;
    @Column(name = "dest_batch_id")
    private UUID destBatchId;
}
