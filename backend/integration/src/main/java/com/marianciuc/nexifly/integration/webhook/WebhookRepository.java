package com.marianciuc.nexifly.integration.webhook;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookRepository extends JpaRepository<WebhookEn, UUID> {

    List<WebhookEn> findByCompanyIdOrderByCreatedAtAsc(UUID companyId);

    List<WebhookEn> findByCompanyIdInAndStatusNot(List<UUID> companyIds, String status);

    long countByCompanyId(UUID companyId);
}
