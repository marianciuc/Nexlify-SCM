package com.marianciuc.nexifly.inventory.transfer;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RebalanceProposalRepository extends JpaRepository<RebalanceProposal, UUID> {

    List<RebalanceProposal> findByOwnerCompanyIdAndStatusOrderByBenefitNetDesc(UUID ownerCompanyId,
                                                                             RebalanceProposal.Status status);

    @Query(value = "SELECT * FROM rebalance_proposals WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<RebalanceProposal> lockById(UUID id);

    /** Open or recently rejected (suppressed, DLG-312: 14 days) proposal for the same route and offer. */
    @Query("""
            SELECT COUNT(p) > 0 FROM RebalanceProposal p
            WHERE p.ownerCompanyId = :owner AND p.offerId = :offerId AND p.fromWarehouseId = :from AND p.toWarehouseId = :to
              AND (p.status = com.marianciuc.nexifly.inventory.transfer.RebalanceProposal.Status.PROPOSED
                   OR (p.suppressedUntil IS NOT NULL AND p.suppressedUntil > :now))
            """)
    boolean blocked(UUID owner, UUID offerId, UUID from, UUID to, Instant now);
}
