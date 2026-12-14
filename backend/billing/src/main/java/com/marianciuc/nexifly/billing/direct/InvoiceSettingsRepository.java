package com.marianciuc.nexifly.billing.direct;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InvoiceSettingsRepository extends JpaRepository<InvoiceSettings, UUID> {
}
