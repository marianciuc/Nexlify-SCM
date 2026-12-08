package com.marianciuc.nexifly.billing.settlement.cash;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CashRegisterRepository extends JpaRepository<CashRegister, UUID> {

    Optional<CashRegister> findByIdAndCompanyId(UUID id, UUID companyId);

    boolean existsByCompanyIdAndCode(UUID companyId, String code);

    List<CashRegister> findByCompanyIdOrderByCode(UUID companyId);

    List<CashRegister> findByCompanyIdAndStatusOrderByCode(UUID companyId, String status);
}
