package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HandlingUnitRepository extends JpaRepository<HandlingUnitEn, UUID> {
    List<HandlingUnitEn> findByShipmentIdOrderBySeq(UUID shipmentId);

    List<HandlingUnitEn> findByShipmentIdInOrderBySeq(Collection<UUID> shipmentIds);

    Optional<HandlingUnitEn> findBySscc(String sscc);
}
