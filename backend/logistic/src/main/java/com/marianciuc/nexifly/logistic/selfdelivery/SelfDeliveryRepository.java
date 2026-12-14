package com.marianciuc.nexifly.logistic.selfdelivery;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Keyed by the carrier: {@code findById(carrierId)} is the only lookup (callers pass the scope's carrier). */
public interface SelfDeliveryRepository extends JpaRepository<SelfDeliverySettingsEn, UUID> {
}
