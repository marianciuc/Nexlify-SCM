package com.marianciuc.nexifly.orders.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.marianciuc.nexifly.orders.domain.entity.DisputeMessageEn;

public interface DisputeMessageRepository extends JpaRepository<DisputeMessageEn, UUID> {
    List<DisputeMessageEn> findByDisputeIdOrderByCreatedAtAsc(UUID disputeId);
}
