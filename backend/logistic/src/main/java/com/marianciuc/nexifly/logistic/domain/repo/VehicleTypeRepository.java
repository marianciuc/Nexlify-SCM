package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.List;

import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VehicleTypeRepository extends JpaRepository<VehicleTypeEn, String> {
    List<VehicleTypeEn> findAllByOrderBySortOrder();
}
