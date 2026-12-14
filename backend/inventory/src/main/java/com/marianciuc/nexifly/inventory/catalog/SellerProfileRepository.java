package com.marianciuc.nexifly.inventory.catalog;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SellerProfileRepository extends JpaRepository<SellerProfile, UUID> {
}
