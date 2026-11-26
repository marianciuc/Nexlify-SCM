package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FulfilmentOrderRefRepository extends JpaRepository<FulfilmentOrderRef, UUID> {
}
