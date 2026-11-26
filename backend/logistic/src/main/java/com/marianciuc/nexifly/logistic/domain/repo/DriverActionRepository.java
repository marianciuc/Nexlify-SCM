package com.marianciuc.nexifly.logistic.domain.repo;

import com.marianciuc.nexifly.logistic.domain.DriverActionEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DriverActionRepository extends JpaRepository<DriverActionEn, String> {
}
