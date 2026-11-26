package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.DriverEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DriverRepository extends JpaRepository<DriverEn, UUID> {
    List<DriverEn> findByCarrierCompanyIdOrderByName(UUID carrierCompanyId);

    Optional<DriverEn> findByUserId(UUID userId);

    Optional<DriverEn> findByEmailIgnoreCase(String email);

    Optional<DriverEn> findBySlug(String slug);
}
