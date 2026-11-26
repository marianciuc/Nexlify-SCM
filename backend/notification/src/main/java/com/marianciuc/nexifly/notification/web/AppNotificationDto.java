package com.marianciuc.nexifly.notification.web;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.notification.domain.NotificationEn;

/** Frontend {@code notifications/types.ts:AppNotification}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AppNotificationDto(
        String id,
        String title,
        String message,
        String type,
        String timestamp,
        boolean read,
        String referenceId,
        String source,
        String href) {

    public static AppNotificationDto from(NotificationEn n) {
        Instant at = n.getCreatedAt();
        return new AppNotificationDto(n.getId().toString(), n.getTitle(), n.getMessage(), n.getType(),
                at == null ? null : at.toString(), n.getReadAt() != null, n.getReferenceId(), n.getSource(),
                n.getHref());
    }
}
