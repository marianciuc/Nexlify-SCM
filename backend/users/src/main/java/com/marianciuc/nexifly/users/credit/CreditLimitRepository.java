package com.marianciuc.nexifly.users.credit;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CreditLimitRepository extends JpaRepository<CreditLimit, UUID> {

    Optional<CreditLimit> findFirstByCompanyIdOrderByCreatedAtDesc(UUID companyId);
}
