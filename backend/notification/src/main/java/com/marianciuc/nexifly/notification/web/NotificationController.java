package com.marianciuc.nexifly.notification.web;

import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.notification.service.NotificationQueryService;
import com.marianciuc.nexifly.notification.service.PreferencesService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * In-app notifications of the caller (frontend-api-map §7). The user comes from the gateway identity
 * ({@code X-User-Id} injected and signed by the gateway, parsed by platform-commons) — never from the browser.
 */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationQueryService notifications;
    private final PreferencesService preferences;

    public NotificationController(NotificationQueryService notifications, PreferencesService preferences) {
        this.notifications = notifications;
        this.preferences = preferences;
    }

    @GetMapping
    public PageResponse<AppNotificationDto> list(@RequestParam(defaultValue = "false") boolean unread,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "50") int size) {
        return notifications.list(me(), unread, page, size);
    }

    @GetMapping("/unread-count")
    public Map<String, Long> unreadCount() {
        return Map.of("count", notifications.unreadCount(me()));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@PathVariable String id) {
        notifications.markRead(me(), id);
        return ResponseEntity.noContent().build();
    }

    /** Legacy verb kept for existing clients. */
    @PatchMapping("/{id}/read")
    public ResponseEntity<Void> markReadPatch(@PathVariable String id) {
        return markRead(id);
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> markAllRead() {
        notifications.markAllRead(me());
        return ResponseEntity.noContent().build();
    }

    @GetMapping({"/preferences", "/settings"})
    public NotificationPreferences getPreferences() {
        return preferences.get(me());
    }

    @PutMapping({"/preferences", "/settings"})
    public NotificationPreferences savePreferences(@RequestBody NotificationPreferences body) {
        return preferences.save(me(), body);
    }

    private static UUID me() {
        return TenantContext.require().userId();
    }
}
