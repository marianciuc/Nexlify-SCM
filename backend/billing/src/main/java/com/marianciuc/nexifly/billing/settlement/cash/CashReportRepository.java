package com.marianciuc.nexifly.billing.settlement.cash;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CashReportRepository extends JpaRepository<CashReport, UUID> {
}
