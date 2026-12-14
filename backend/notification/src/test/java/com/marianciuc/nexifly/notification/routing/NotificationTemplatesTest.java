package com.marianciuc.nexifly.notification.routing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** pl/en/ru texts of the edition-2 templates: complete in every language, placeholders and nested keys. */
class NotificationTemplatesTest {

    private final NotificationTemplates templates = new NotificationTemplates();

    private static Set<Object> keys(String locale) throws Exception {
        Properties p = new Properties();
        try (var in = NotificationTemplatesTest.class.getClassLoader()
                .getResourceAsStream("i18n/notifications_" + locale + ".properties")) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p.keySet();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "ru"})
    void everyLanguageHasEveryPolishKey(String locale) throws Exception {
        assertThat(keys(locale)).containsExactlyInAnyOrderElementsOf(keys("pl"));
    }

    @Test
    void rendersPerLocaleWithNamedPlaceholders() {
        Map<String, String> p = Map.of("number", "ZO/2026/11/0018", "title", "Folia", "deadline", "01.12.2026 11:00");
        assertThat(templates.title("rfq-invitation", "pl", p)).isEqualTo("Zaproszenie do zapytania ZO/2026/11/0018");
        assertThat(templates.title("rfq-invitation", "en", p)).isEqualTo("Invitation to request ZO/2026/11/0018");
        assertThat(templates.title("rfq-invitation", "ru", p)).isEqualTo("Приглашение к запросу ZO/2026/11/0018");
        assertThat(templates.message("rfq-invitation", "en-GB", p)).isEqualTo("Folia. Bids are due by 01.12.2026 11:00.");
    }

    @Test
    void atValuesAreKeysRenderedInTheSameLanguage() {
        Map<String, String> p = Map.of("name", "AGRO", "reason", "@reason.blocked.FRAUD_SUSPECTED");
        assertThat(templates.message("company-status.blocked", "ru", p)).contains("подозрение на мошенничество");
        assertThat(templates.text("@source.tenders", "en")).isEqualTo("Tenders");
        assertThat(templates.text("Zakupy", "en")).isEqualTo("Zakupy");
        assertThat(templates.text(null, "en")).isNull();
    }

    @Test
    void missingPlaceholdersAndKeysDegradeGracefully() {
        assertThat(templates.title("rfq-invitation", "pl", Map.of())).isEqualTo("Zaproszenie do zapytania");
        assertThat(templates.render("no.such.key", "ru", null)).isEqualTo("no.such.key");
        assertThat(templates.has("low-stock.title")).isTrue();
        assertThat(templates.has("low-stock")).isFalse();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"null,pl", "'',pl", "en,en", "EN-us,en", "ru_RU,ru", "de,pl", "pl-PL,pl"})
    void normalizesLocales(String in, String expected) {
        assertThat(NotificationTemplates.normalize(in)).isEqualTo(expected);
    }
}
