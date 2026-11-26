package com.marianciuc.nexifly.notification.service;

import java.time.Clock;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.notification.domain.NotificationEn;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import com.marianciuc.nexifly.notification.web.AppNotificationDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the in-app history; every method is scoped to the caller (foreign id → 404, note 12 §8). */
@Service
public class NotificationQueryService {

    public static final String NOT_FOUND = "NOTIFICATION_NOT_FOUND";

    private final NotificationRepository repository;
    private final Clock clock;

    public NotificationQueryService(NotificationRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<AppNotificationDto> list(UUID userId, boolean unreadOnly, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        Page<NotificationEn> result = unreadOnly
                ? repository.findByRecipientUserIdAndReadAtIsNullOrderByCreatedAtDesc(userId, pageable)
                : repository.findByRecipientUserIdOrderByCreatedAtDesc(userId, pageable);
        return PageResponse.from(result, AppNotificationDto::from);
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return repository.countByRecipientUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public void markRead(UUID userId, String rawId) {
        UUID id;
        try {
            id = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException(NOT_FOUND, "Notification not found");
        }
        NotificationEn n = repository.findByIdAndRecipientUserId(id, userId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND, "Notification not found"));
        if (n.getReadAt() == null) {
            n.setReadAt(clock.instant());
        }
    }

    @Transactional
    public int markAllRead(UUID userId) {
        return repository.markAllRead(userId, clock.instant());
    }
}
