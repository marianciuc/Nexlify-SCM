package com.marianciuc.nexifly.integration.importing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImportJobRepository extends JpaRepository<ImportJobEn, Long> {

    List<ImportJobEn> findByCompanyIdOrderByCreatedAtDesc(UUID companyId);

    List<ImportJobEn> findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(UUID companyId, UUID connectionId);

    Optional<ImportJobEn> findByCompanyIdAndIdempotencyKey(UUID companyId, String idempotencyKey);

    Optional<ImportJobEn> findByConnectionIdAndFileSha256AndDryRun(UUID connectionId, String fileSha256, boolean dryRun);

    Optional<ImportJobEn> findFirstByConnectionIdAndKindAndDryRunFalseAndStatusInOrderByCreatedAtDesc(
            UUID connectionId, String kind, List<String> statuses);
}
