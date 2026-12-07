package com.marianciuc.nexifly.inventory.trade.purchase;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseOrderLineRepository extends JpaRepository<PurchaseOrderLine, UUID> {

    List<PurchaseOrderLine> findByOrderIdOrderByLineNo(UUID orderId);

    void deleteByOrderId(UUID orderId);
}
