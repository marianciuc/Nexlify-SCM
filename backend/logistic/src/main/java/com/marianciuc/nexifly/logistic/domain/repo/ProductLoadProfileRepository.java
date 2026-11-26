package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.ProductLoadProfileEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductLoadProfileRepository extends JpaRepository<ProductLoadProfileEn, UUID> {
}
