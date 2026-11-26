package com.marianciuc.nexifly.logistic.domain.repo;

import java.util.UUID;

import com.marianciuc.nexifly.logistic.domain.DeliveryQuoteEn;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryQuoteRepository extends JpaRepository<DeliveryQuoteEn, UUID> {
}
