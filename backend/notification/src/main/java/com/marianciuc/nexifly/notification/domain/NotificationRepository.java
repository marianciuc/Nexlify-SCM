package com.marianciuc.nexifly.notification.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<NotificationEn, UUID> {

    Page<NotificationEn> findByRecipientUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<NotificationEn> findByRecipientUserIdAndReadAtIsNullOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Optional<NotificationEn> findByIdAndRecipientUserId(UUID id, UUID userId);

    long countByRecipientUserIdAndReadAtIsNull(UUID userId);

    boolean existsBySourceEventIdAndRecipientUserId(UUID sourceEventId, UUID userId);

    /** Fan-out (ADR-017): rows the shared consumer stored for an event, for the users connected to this pod. */
    List<NotificationEn> findBySourceEventIdAndRecipientUserIdIn(UUID sourceEventId, Collection<UUID> userIds);

    @Modifying
    @Query("update NotificationEn n set n.readAt = :at where n.recipientUserId = :userId and n.readAt is null")
    int markAllRead(@Param("userId") UUID userId, @Param("at") Instant at);
}
