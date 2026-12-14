package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.PlanningParamsEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanningParamsRepository extends JpaRepository<PlanningParamsEn, UUID> {
}
