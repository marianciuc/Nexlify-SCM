package com.marianciuc.nexifly.inventory.transfer;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RebalanceSettingsRepository extends JpaRepository<RebalanceSettings, UUID> {
}
