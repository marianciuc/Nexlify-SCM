package com.marianciuc.nexifly.inventory.pricing;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MarginOverrideRepository extends JpaRepository<MarginOverride, UUID> {

    Optional<MarginOverride> findFirstByOfferIdOrderByApprovedAtDesc(UUID offerId);
}
