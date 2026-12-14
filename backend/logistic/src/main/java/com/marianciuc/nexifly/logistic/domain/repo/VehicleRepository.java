package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VehicleRepository extends JpaRepository<VehicleEn, UUID> {
    List<VehicleEn> findByCarrierCompanyIdOrderByPlate(UUID carrierCompanyId);

    Optional<VehicleEn> findByCarrierCompanyIdAndSlug(UUID carrierCompanyId, String slug);

    Optional<VehicleEn> findByCarrierCompanyIdAndPlate(UUID carrierCompanyId, String plate);
}
