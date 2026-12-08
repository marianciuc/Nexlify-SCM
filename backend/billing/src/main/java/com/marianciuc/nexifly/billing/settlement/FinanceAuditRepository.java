package com.marianciuc.nexifly.billing.settlement;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

/** Append-only access to the finance log: save and read methods only, no delete and no bulk update. */
public interface FinanceAuditRepository extends Repository<FinanceAuditEntry, UUID> {

    <S extends FinanceAuditEntry> S save(S entry);

    Optional<FinanceAuditEntry> findById(UUID id);

    List<FinanceAuditEntry> findByCompanyIdAndEntityIdOrderByAtAsc(UUID companyId, UUID entityId);
}
