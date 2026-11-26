package com.marianciuc.nexifly.notification.email;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.springframework.stereotype.Component;

/**
 * Plain-text Polish e-mails (note 12 §5). Bodies carry only the title, a short message and a portal link — no amounts
 * or bank details (note 12 §8). User-provided text is sanitized: no control characters, no header injection.
 */
@Component
public class EmailComposer {

    private final String portalUrl;

    public EmailComposer(NotificationProperties properties) {
        this.portalUrl = properties.portalUrl();
    }

    public String subject(String title) {
        return "[Nexlify] " + oneLine(title, 200);
    }

    public String body(String title, String message, String href) {
        String link = portalUrl + (href == null || !href.startsWith("/") ? "/notifications" : href);
        return "Dzień dobry,\n\n"
                + oneLine(title, 255) + "\n"
                + clean(message, 2000) + "\n\n"
                + "Szczegóły: " + link + "\n\n"
                + "—\nNexlify · wiadomość wysłana automatycznie, prosimy na nią nie odpowiadać.\n"
                + "Ustawienia powiadomień: " + portalUrl + "/settings\n";
    }

    static String oneLine(String s, int max) {
        String v = s == null ? "" : s.replaceAll("[\\r\\n\\t\\p{Cntrl}]+", " ").trim();
        return v.length() > max ? v.substring(0, max) : v;
    }

    static String clean(String s, int max) {
        String v = s == null ? "" : s.replaceAll("[\\p{Cntrl}&&[^\\n]]+", " ").trim();
        return v.length() > max ? v.substring(0, max) : v;
    }
}
