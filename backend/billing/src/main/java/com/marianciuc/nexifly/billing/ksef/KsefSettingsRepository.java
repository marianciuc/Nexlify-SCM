package com.marianciuc.nexifly.billing.ksef;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface KsefSettingsRepository extends JpaRepository<KsefSettings, UUID> {
}
