package com.marianciuc.nexifly.inventory.trade.purchase;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

    Optional<PurchaseOrder> findByIdAndCompanyId(UUID id, UUID companyId);

    /** The order taken {@code FOR UPDATE}: concurrent writers of one order queue up. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM PurchaseOrder o WHERE o.id = :id AND o.companyId = :companyId")
    Optional<PurchaseOrder> lockByIdAndCompanyId(@Param("id") UUID id, @Param("companyId") UUID companyId);
}
