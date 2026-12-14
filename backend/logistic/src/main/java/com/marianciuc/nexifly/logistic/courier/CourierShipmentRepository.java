package com.marianciuc.nexifly.logistic.courier;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CourierShipmentRepository extends JpaRepository<CourierShipmentEn, UUID> {

    Optional<CourierShipmentEn> findByIdAndSellerCompanyId(UUID id, UUID sellerCompanyId);

    @Query("""
            SELECT c FROM CourierShipmentEn c WHERE c.sellerCompanyId = :seller
              AND (:status IS NULL OR c.status = :status)
              AND (:sourceId IS NULL OR c.sourceId = :sourceId)
              AND (:orderId IS NULL OR c.orderId = :orderId)
            ORDER BY c.createdAt DESC""")
    List<CourierShipmentEn> search(@Param("seller") UUID seller, @Param("status") CourierStatus status,
                                   @Param("sourceId") UUID sourceId, @Param("orderId") UUID orderId, Pageable page);

    @Query("SELECT c FROM CourierShipmentEn c WHERE c.orderId = :orderId AND (c.sellerCompanyId = :company OR c.buyerCompanyId = :company) ORDER BY c.createdAt")
    List<CourierShipmentEn> findOfOrderForParty(@Param("orderId") UUID orderId, @Param("company") UUID company);

    boolean existsByShipmentIdAndStatusNotIn(UUID shipmentId, List<CourierStatus> statuses);

    @Query("SELECT c.id FROM CourierShipmentEn c WHERE c.nextPollAt IS NOT NULL AND c.nextPollAt <= :now ORDER BY c.nextPollAt")
    List<UUID> dueForPoll(@Param("now") Instant now, Pageable page);
}
