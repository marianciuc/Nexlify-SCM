package com.marianciuc.nexifly.billing.settlement.cash;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CashReportRepository extends JpaRepository<CashReport, UUID> {

    /** The register's latest report (closed or reopened). */
    Optional<CashReport> findFirstByRegisterIdOrderByPeriodFromDesc(UUID registerId);

    /** The latest report with {@code status} that ends before {@code day}. */
    Optional<CashReport> findFirstByRegisterIdAndStatusAndPeriodToBeforeOrderByPeriodToDesc(UUID registerId,
                                                                                            String status,
                                                                                            LocalDate day);

    boolean existsByRegisterId(UUID registerId);
}
