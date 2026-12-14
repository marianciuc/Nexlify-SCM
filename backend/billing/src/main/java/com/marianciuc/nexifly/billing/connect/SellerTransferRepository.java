package com.marianciuc.nexifly.billing.connect;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SellerTransferRepository extends JpaRepository<SellerTransfer, UUID> {

    List<SellerTransfer> findBySellerCompanyIdOrderByCreatedAtDesc(UUID sellerCompanyId);

    List<SellerTransfer> findByPaymentIdIn(Collection<UUID> paymentIds);

    boolean existsByPaymentIdAndKind(UUID paymentId, String kind);

    java.util.Optional<SellerTransfer> findFirstByPaymentIdAndKind(UUID paymentId, String kind);

    /** Transfers waiting for the account / a retry, or with a reversal to send. */
    @Query("select t.id from SellerTransfer t where t.kind = 'TRANSFER' and t.attempts < :max and (t.status = 'PENDING' or "
            + "(t.status = 'PAID' and t.reversePending > 0)) order by t.createdAt")
    List<UUID> findOpenIds(@Param("max") int maxAttempts, org.springframework.data.domain.Pageable page);

    @Query("select t.id from SellerTransfer t where t.kind = 'TRANSFER' and t.sellerCompanyId = :seller and t.attempts < :max and "
            + "(t.status = 'PENDING' or (t.status = 'PAID' and t.reversePending > 0)) order by t.createdAt")
    List<UUID> findOpenIdsOf(@Param("seller") UUID seller, @Param("max") int maxAttempts);

    long countBySellerCompanyIdAndKindAndStatus(UUID sellerCompanyId, String kind, String status);
}
