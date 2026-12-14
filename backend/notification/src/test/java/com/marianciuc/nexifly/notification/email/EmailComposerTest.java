package com.marianciuc.nexifly.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.notification.config.NotificationProperties;
import org.junit.jupiter.api.Test;

/** E-mail frame in pl/en/ru; the edition-1 Polish body is unchanged. */
class EmailComposerTest {

    final EmailComposer composer = new EmailComposer(new NotificationProperties("http://portal", null, true, null, null));

    @Test
    void polishBodyStaysTheSameAsBefore() {
        assertThat(composer.body("T", "M", "/buyer/orders")).isEqualTo("""
                Dzień dobry,

                T
                M

                Szczegóły: http://portal/buyer/orders

                —
                Nexlify · wiadomość wysłana automatycznie, prosimy na nią nie odpowiadać.
                Ustawienia powiadomień: http://portal/settings
                """);
    }

    @Test
    void englishAndRussianFramesAndUnknownLocaleFallsBackToPolish() {
        assertThat(composer.body("T", "M", null, "en")).startsWith("Hello,").contains("Details: http://portal/notifications");
        assertThat(composer.body("T", "M", "x", "ru")).startsWith("Здравствуйте!").contains("Настройки уведомлений:");
        assertThat(composer.body("T", "M", "/a", "de")).startsWith("Dzień dobry,");
        assertThat(composer.body("T", "M", "/a", null)).startsWith("Dzień dobry,");
    }

    @Test
    void digestIsCappedAndSanitized() {
        List<String[]> lines = new ArrayList<>();
        for (int i = 0; i < 105; i++) {
            lines.add(new String[] {"Line\r\n" + i});
        }
        String body = composer.digestBody("en", lines, "/supplier/inventory/stock");
        assertThat(body).contains("• Line 0\n", "• Line 99\n", "…\n").doesNotContain("Line 100");
        assertThat(composer.digestSubject("xx", 3)).isEqualTo("[Nexlify] Podsumowanie powiadomień (3)");
    }
}
