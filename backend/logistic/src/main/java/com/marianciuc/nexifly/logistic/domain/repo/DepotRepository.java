package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.DepotEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepotRepository extends JpaRepository<DepotEn, UUID> {
    List<DepotEn> findByCarrierCompanyIdOrderByCode(UUID carrierCompanyId);

    Optional<DepotEn> findByCarrierCompanyIdAndCode(UUID carrierCompanyId, String code);
}
