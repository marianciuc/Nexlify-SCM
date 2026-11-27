package com.marianciuc.nexifly.notification.email;

import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.springframework.stereotype.Component;

/**
 * Plain-text e-mails in {@code pl} (default), {@code en} and {@code ru} (note 12 §5). Bodies carry only the title, a
 * short message and a portal link — no amounts or bank details (note 12 §8). User-provided text is sanitized: no
 * control characters, no header injection.
 */
@Component
public class EmailComposer {

    /** Greeting, "details", footer, settings label, digest subject, digest intro. */
    record Frame(String greeting, String details, String footer, String settings, String digestSubject,
                 String digestIntro) {
    }

    private static final Map<String, Frame> FRAMES = Map.of(
            "pl", new Frame("Dzień dobry,", "Szczegóły: ",
                    "Nexlify · wiadomość wysłana automatycznie, prosimy na nią nie odpowiadać.",
                    "Ustawienia powiadomień: ", "Podsumowanie powiadomień", "Zebrane powiadomienia:"),
            "en", new Frame("Hello,", "Details: ",
                    "Nexlify · this message was sent automatically, please do not reply.",
                    "Notification settings: ", "Notification digest", "Collected notifications:"),
            "ru", new Frame("Здравствуйте!", "Подробнее: ",
                    "Nexlify · письмо отправлено автоматически, пожалуйста, не отвечайте на него.",
                    "Настройки уведомлений: ", "Сводка уведомлений", "Собранные уведомления:"));

    private final String portalUrl;

    public EmailComposer(NotificationProperties properties) {
        this.portalUrl = properties.portalUrl();
    }

    public String subject(String title) {
        return "[Nexlify] " + oneLine(title, 200);
    }

    public String body(String title, String message, String href) {
        return body(title, message, href, "pl");
    }

    public String body(String title, String message, String href, String locale) {
        Frame f = frame(locale);
        return f.greeting() + "\n\n"
                + oneLine(title, 255) + "\n"
                + clean(message, 2000) + "\n\n"
                + f.details() + link(href) + "\n\n"
                + footer(f);
    }

    /** Subject of a digest e-mail with {@code count} entries. */
    public String digestSubject(String locale, int count) {
        return "[Nexlify] " + frame(locale).digestSubject() + " (" + count + ")";
    }

    /** One e-mail for the collected lines (title — message) of one recipient and template. */
    public String digestBody(String locale, List<String[]> titleMessageLines, String href) {
        Frame f = frame(locale);
        StringBuilder b = new StringBuilder(f.greeting()).append("\n\n").append(f.digestIntro()).append("\n\n");
        int shown = 0;
        for (String[] line : titleMessageLines) {
            if (shown++ == 100) {
                b.append("…\n");
                break;
            }
            b.append("• ").append(oneLine(line[0], 255));
            String msg = line.length > 1 ? oneLine(line[1], 500) : "";
            if (!msg.isEmpty()) {
                b.append(" — ").append(msg);
            }
            b.append('\n');
        }
        return b.append('\n').append(f.details()).append(link(href)).append("\n\n").append(footer(f)).toString();
    }

    private String link(String href) {
        return portalUrl + (href == null || !href.startsWith("/") ? "/notifications" : href);
    }

    private String footer(Frame f) {
        return "—\n" + f.footer() + "\n" + f.settings() + portalUrl + "/settings\n";
    }

    private static Frame frame(String locale) {
        Frame f = locale == null ? null : FRAMES.get(locale);
        return f == null ? FRAMES.get("pl") : f;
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
