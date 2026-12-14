package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.notification.web.AppNotificationDto;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Addressed live push (F-08, note 12 §3): only the recipient's own /user destinations, never a broadcast. */
class LivePusherTest {

    final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    final LivePusher pusher = new LivePusher(messaging);
    final UUID user = UUID.randomUUID();

    @Test
    void typeSelectsTheUserTopic() {
        assertThat(LivePusher.destinationFor("ORDER")).isEqualTo(LivePusher.TOPIC_ORDERS);
        assertThat(LivePusher.destinationFor("ALERT")).isEqualTo(LivePusher.TOPIC_ALERTS);
        assertThat(LivePusher.destinationFor("SYSTEM")).isEqualTo(LivePusher.TOPIC_NOTIFICATIONS);
        assertThat(LivePusher.destinationFor(null)).isEqualTo(LivePusher.TOPIC_NOTIFICATIONS);
    }

    @Test
    void payloadOmitsAbsentOptionalFields() {
        Map<String, Object> minimal = LivePusher.payload(dto(null, null, null));
        assertThat(minimal).containsOnlyKeys("id", "title", "message", "type", "timestamp", "read");

        Map<String, Object> full = LivePusher.payload(dto("ZAM/1", "Zakupy", "/buyer/orders/1"));
        assertThat(full).containsEntry("referenceId", "ZAM/1").containsEntry("source", "Zakupy")
                .containsEntry("href", "/buyer/orders/1").containsEntry("read", false);
    }

    @Test
    void pushSendsToTheRecipientOnly() {
        AppNotificationDto n = dto("ZAM/1", null, null);
        pusher.push(user, n);
        verify(messaging).convertAndSendToUser(eq(user.toString()), eq(LivePusher.TOPIC_ORDERS), any(Object.class));
    }

    @Test
    void failedPushIsSwallowedBecauseTheRowStaysInHistory() {
        doThrow(new MessageDeliveryException("broker down"))
                .when(messaging).convertAndSendToUser(anyString(), anyString(), any(Object.class));
        assertThatCode(() -> pusher.push(user, dto(null, null, null))).doesNotThrowAnyException();
    }

    private static AppNotificationDto dto(String ref, String source, String href) {
        return new AppNotificationDto(UUID.randomUUID().toString(), "T", "M", "ORDER", "2026-11-26T10:00:00Z", false,
                ref, source, href);
    }
}
