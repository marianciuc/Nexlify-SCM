package com.marianciuc.nexifly.integration.export;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExportJobRepository extends JpaRepository<ExportJobEn, UUID> {

    List<ExportJobEn> findByCompanyIdOrderByCreatedAtDesc(UUID companyId);
}
