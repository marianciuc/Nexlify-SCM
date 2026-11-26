package com.marianciuc.nexifly.notification.config;

import java.util.List;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param portalUrl             base URL of the web portal used in e-mail links
 * @param mailFrom              sender address of notification e-mails
 * @param emailEnabled          master switch for the e-mail channel
 * @param allowedOriginPatterns WebSocket origins (no {@code *}, note 12 §8)
 * @param platformCompanyId     tenant of the platform (logistics operators, moderators)
 */
@ConfigurationProperties("nexlify.notification")
public record NotificationProperties(
        String portalUrl,
        String mailFrom,
        boolean emailEnabled,
        List<String> allowedOriginPatterns,
        UUID platformCompanyId) {

    public NotificationProperties {
        portalUrl = portalUrl == null || portalUrl.isBlank() ? "http://localhost:5173" : portalUrl.replaceAll("/+$", "");
        mailFrom = mailFrom == null || mailFrom.isBlank() ? "powiadomienia@nexlify.pl" : mailFrom;
        allowedOriginPatterns = allowedOriginPatterns == null || allowedOriginPatterns.isEmpty()
                ? List.of("http://localhost:*") : List.copyOf(allowedOriginPatterns);
        platformCompanyId = platformCompanyId == null
                ? UUID.fromString("00000000-0000-0000-0000-000000000001") : platformCompanyId;
    }
}
