package com.marianciuc.nexifly.integration.registry;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RegistryCheckRepository extends JpaRepository<RegistryCheckEn, UUID> {

    Optional<RegistryCheckEn> findByCaseId(UUID caseId);

    List<RegistryCheckEn> findTop20ByStatusAndStartedAtBeforeOrderByStartedAtAsc(String status, Instant before);
}
