package com.marianciuc.nexifly.inventory.pricing;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PricingBuyerRepository extends JpaRepository<PricingBuyer, UUID> {
}
