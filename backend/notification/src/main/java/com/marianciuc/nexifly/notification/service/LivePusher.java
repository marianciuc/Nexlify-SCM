package com.marianciuc.nexifly.notification.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.notification.web.AppNotificationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Pushes a stored notification to the recipient's own STOMP sessions only ({@code convertAndSendToUser}; the client
 * subscribes {@code /user/topic/...}). Nothing is broadcast (F-08).
 */
@Component
public class LivePusher {

    public static final String TOPIC_NOTIFICATIONS = "/topic/notifications";
    public static final String TOPIC_ORDERS = "/topic/orders";
    public static final String TOPIC_ALERTS = "/topic/alerts";

    private static final Logger log = LoggerFactory.getLogger(LivePusher.class);

    private final SimpMessagingTemplate messaging;

    public LivePusher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    public void push(UUID userId, AppNotificationDto n) {
        try {
            messaging.convertAndSendToUser(userId.toString(), destinationFor(n.type()), payload(n));
        } catch (RuntimeException e) {
            log.warn("Live push to {} failed (stays in history): {}", userId, e.getMessage());
        }
    }

    static String destinationFor(String type) {
        if ("ORDER".equals(type)) {
            return TOPIC_ORDERS;
        }
        if ("ALERT".equals(type)) {
            return TOPIC_ALERTS;
        }
        return TOPIC_NOTIFICATIONS;
    }

    /** AppNotification fields; {@code referenceId} doubles as the id the client merges with REST history. */
    static Map<String, Object> payload(AppNotificationDto n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.id());
        m.put("title", n.title());
        m.put("message", n.message());
        m.put("type", n.type());
        m.put("timestamp", n.timestamp());
        m.put("read", n.read());
        if (n.referenceId() != null) {
            m.put("referenceId", n.referenceId());
        }
        if (n.source() != null) {
            m.put("source", n.source());
        }
        if (n.href() != null) {
            m.put("href", n.href());
        }
        return m;
    }
}
