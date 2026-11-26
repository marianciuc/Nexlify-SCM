package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PickupPointRepository extends JpaRepository<PickupPointEn, UUID> {
    List<PickupPointEn> findByOwnerCompanyIdOrderByCode(UUID ownerCompanyId);
}
