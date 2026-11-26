package com.marianciuc.nexifly.users.auth;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** {@code account/types.ts:UserSession}. */
public record UserSessionDto(String id, String device, String detail, String kind, boolean current) {

    private static final DateTimeFormatter SINCE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Warsaw"));

    static UserSessionDto of(SessionStore.RefreshData s, boolean current) {
        String ua = s.device() == null ? "" : s.device();
        String lower = ua.toLowerCase(Locale.ROOT);
        boolean mobile = lower.contains("mobile") || lower.contains("android") || lower.contains("iphone");
        return new UserSessionDto(s.sessionId(), deviceName(lower), "od " + SINCE.format(s.createdAt()),
                mobile ? "mobile" : "desktop", current);
    }

    private static String deviceName(String ua) {
        String browser = ua.contains("edg/") ? "Edge" : ua.contains("firefox") ? "Firefox"
                : ua.contains("chrome") ? "Chrome" : ua.contains("safari") ? "Safari"
                : ua.isBlank() ? "Nieznane urządzenie" : "Przeglądarka";
        String os = ua.contains("windows") ? "Windows" : ua.contains("mac os") ? "macOS" : ua.contains("android")
                ? "Android" : ua.contains("iphone") ? "iOS" : ua.contains("linux") ? "Linux" : "";
        return os.isEmpty() ? browser : browser + " · " + os;
    }
}
