package com.marianciuc.nexifly.billing.commission;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CommissionAccrualRepository extends JpaRepository<CommissionAccrual, UUID> {

    Optional<CommissionAccrual> findByOrderIdAndKindAndSourceRef(UUID orderId, String kind, String sourceRef);

    List<CommissionAccrual> findAllByOrderByAccruedAtDesc();

    List<CommissionAccrual> findByOrderId(UUID orderId);

    @Query("select a from CommissionAccrual a where a.invoiceId is null and a.period <= :period order by a.sellerCompanyId, a.accruedAt")
    List<CommissionAccrual> findUninvoicedUpTo(@Param("period") String period);
}
