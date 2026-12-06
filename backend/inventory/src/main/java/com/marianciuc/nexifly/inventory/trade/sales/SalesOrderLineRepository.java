package com.marianciuc.nexifly.inventory.trade.sales;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesOrderLineRepository extends JpaRepository<SalesOrderLine, UUID> {

    List<SalesOrderLine> findByOrderIdOrderByLineNo(UUID orderId);

    void deleteByOrderId(UUID orderId);
}
