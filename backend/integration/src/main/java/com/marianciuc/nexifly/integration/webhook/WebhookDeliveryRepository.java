package com.marianciuc.nexifly.integration.webhook;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDeliveryEn, UUID> {

    List<WebhookDeliveryEn> findByCompanyIdOrderByCreatedAtDesc(UUID companyId, Pageable page);

    List<WebhookDeliveryEn> findByCompanyIdAndWebhookIdOrderByCreatedAtDesc(UUID companyId, UUID webhookId,
                                                                           Pageable page);

    boolean existsByWebhookIdAndEventIdAndResendOfIsNullAndTestFalse(UUID webhookId, UUID eventId);

    long countByWebhookIdAndStatusIn(UUID webhookId, List<String> statuses);

    @Query("select d.status, count(d) from WebhookDeliveryEn d where d.companyId = ?1 and d.createdAt >= ?2 group by d.status")
    List<Object[]> countByStatusSince(UUID companyId, Instant since);
}
