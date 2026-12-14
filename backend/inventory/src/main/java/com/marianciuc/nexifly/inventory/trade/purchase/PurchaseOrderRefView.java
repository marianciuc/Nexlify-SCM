package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.util.UUID;

/** What billing needs of a purchase order to register a supplier invoice against it. */
public record PurchaseOrderRefView(UUID id, String number, UUID counterpartyId, String status, BigDecimal totalGross) {

    static PurchaseOrderRefView of(PurchaseOrder o) {
        return new PurchaseOrderRefView(o.getId(), o.getNumber(), o.getCounterpartyId(), o.getStatus(),
                o.getTotalGross());
    }
}
