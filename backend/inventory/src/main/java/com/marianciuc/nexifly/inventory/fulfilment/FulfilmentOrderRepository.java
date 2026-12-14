package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FulfilmentOrderRepository extends JpaRepository<FulfilmentOrder, UUID> {

    List<FulfilmentOrder> findBySellerCompanyIdAndStatusNot(UUID sellerCompanyId, FulfilmentOrder.Status status);

    Optional<FulfilmentOrder> findByOrderIdAndSellerCompanyId(UUID orderId, UUID sellerCompanyId);

    Optional<FulfilmentOrder> findFirstByOrderNumberAndSellerCompanyId(String orderNumber, UUID sellerCompanyId);

    List<FulfilmentOrder> findByOrderId(UUID orderId);

    @Query(value = "SELECT * FROM fulfilment_orders WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<FulfilmentOrder> lockById(UUID id);
}
