package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.notification.domain.NotificationEn;
import com.marianciuc.nexifly.notification.domain.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/** In-app history scoped to the caller (note 12 §8: foreign or malformed id → 404). */
class NotificationQueryServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T10:00:00Z");
    final NotificationRepository repository = mock(NotificationRepository.class);
    final NotificationQueryService service = new NotificationQueryService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
    final UUID user = UUID.randomUUID();

    @Test
    void listUsesTheUnreadQueryAndClampsPaging() {
        NotificationEn n = row(null);
        when(repository.findByRecipientUserIdAndReadAtIsNullOrderByCreatedAtDesc(eq(user), any()))
                .thenReturn(new PageImpl<>(List.of(n), PageRequest.of(0, 1), 1));
        var page = service.list(user, true, -3, 0);
        assertThat(page.content()).singleElement().satisfies(d -> {
            assertThat(d.id()).isEqualTo(n.getId().toString());
            assertThat(d.read()).isFalse();
        });
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByRecipientUserIdAndReadAtIsNullOrderByCreatedAtDesc(eq(user), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(1);
    }

    @Test
    void listAllCapsThePageSizeAt200() {
        when(repository.findByRecipientUserIdOrderByCreatedAtDesc(eq(user), any()))
                .thenReturn(new PageImpl<>(List.of(row(NOW)), PageRequest.of(2, 200), 401));
        var page = service.list(user, false, 2, 10_000);
        assertThat(page.content()).singleElement().matches(d -> d.read());
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByRecipientUserIdOrderByCreatedAtDesc(eq(user), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(200);
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
    }

    @Test
    void unreadCountAndMarkAllReadDelegateWithTheClock() {
        when(repository.countByRecipientUserIdAndReadAtIsNull(user)).thenReturn(7L);
        when(repository.markAllRead(user, NOW)).thenReturn(3);
        assertThat(service.unreadCount(user)).isEqualTo(7);
        assertThat(service.markAllRead(user)).isEqualTo(3);
    }

    @Test
    void malformedIdIsNotFound() {
        assertThatThrownBy(() -> service.markRead(user, "not-a-uuid"))
                .isInstanceOf(NotFoundException.class).hasMessageContaining("not found");
    }

    @Test
    void foreignIdIsNotFound() {
        UUID id = UUID.randomUUID();
        when(repository.findByIdAndRecipientUserId(id, user)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.markRead(user, id.toString())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void markReadSetsTheTimestampOnceOnly() {
        NotificationEn unread = row(null);
        when(repository.findByIdAndRecipientUserId(unread.getId(), user)).thenReturn(Optional.of(unread));
        service.markRead(user, unread.getId().toString());
        assertThat(unread.getReadAt()).isEqualTo(NOW);

        Instant earlier = NOW.minusSeconds(3600);
        NotificationEn read = row(earlier);
        when(repository.findByIdAndRecipientUserId(read.getId(), user)).thenReturn(Optional.of(read));
        service.markRead(user, read.getId().toString());
        assertThat(read.getReadAt()).isEqualTo(earlier);
    }

    private NotificationEn row(Instant readAt) {
        NotificationEn n = new NotificationEn();
        n.setId(UUID.randomUUID());
        n.setRecipientUserId(user);
        n.setType("ORDER");
        n.setCategory("orders");
        n.setTitle("T");
        n.setMessage("M");
        n.setCreatedAt(NOW.minusSeconds(60));
        n.setReadAt(readAt);
        return n;
    }
}
