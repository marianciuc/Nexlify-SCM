package com.marianciuc.nexifly.inventory.trade.sales;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface SalesOrderRepository extends JpaRepository<SalesOrder, UUID> {

    Optional<SalesOrder> findByIdAndCompanyId(UUID id, UUID companyId);

    /** The order taken {@code FOR UPDATE}: concurrent writers of one order queue up. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM SalesOrder o WHERE o.id = :id AND o.companyId = :companyId")
    Optional<SalesOrder> lockByIdAndCompanyId(@Param("id") UUID id, @Param("companyId") UUID companyId);
}
