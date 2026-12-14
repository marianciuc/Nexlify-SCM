package com.marianciuc.nexifly.inventory.moderation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductProposalRepository extends JpaRepository<ProductProposal, UUID> {

    List<ProductProposal> findByProposerCompanyIdOrderBySubmittedAtDesc(UUID proposerCompanyId);

    List<ProductProposal> findBySourceAndStatusInOrderBySubmittedAtDesc(String source, Collection<String> statuses);

    Optional<ProductProposal> findByIdAndSource(UUID id, String source);

    List<ProductProposal> findByMasterProductIdAndStatusIn(UUID masterProductId, Collection<String> statuses);

    @Query("select count(p) from ProductProposal p where p.source = 'PROPOSAL' and p.status in :statuses "
            + "and p.decidedAt >= :since")
    long countDecidedSince(Collection<String> statuses, Instant since);
}
