package com.marianciuc.nexifly.notification.routing;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * In-app and e-mail texts of the edition-2 templates (note 12 §2) in {@code pl}, {@code en} and {@code ru}
 * ({@code i18n/notifications_<lang>.properties}, UTF-8). Keys are {@code <textKey>.title} and
 * {@code <textKey>.message}; placeholders are named ({@code {number}}). A key missing in en/ru falls back to pl. The
 * recipient's {@code locale} (projection {@code recipients}) selects the language; anything else renders Polish.
 */
@Component
public class NotificationTemplates {

    public static final String DEFAULT_LOCALE = "pl";
    public static final List<String> LOCALES = List.of("pl", "en", "ru");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z0-9_]+)}");

    private final Map<String, Properties> bundles = new HashMap<>();

    public NotificationTemplates() {
        for (String locale : LOCALES) {
            bundles.put(locale, load("i18n/notifications_" + locale + ".properties"));
        }
    }

    /** {@code pl}, {@code en} or {@code ru} for a stored/requested locale ({@code en-GB} → {@code en}). */
    public static String normalize(String locale) {
        if (locale == null || locale.isBlank()) {
            return DEFAULT_LOCALE;
        }
        String lang = locale.trim().toLowerCase(Locale.ROOT);
        int cut = lang.indexOf('-') >= 0 ? lang.indexOf('-') : lang.indexOf('_');
        if (cut > 0) {
            lang = lang.substring(0, cut);
        }
        return LOCALES.contains(lang) ? lang : DEFAULT_LOCALE;
    }

    public boolean has(String key) {
        return bundles.get(DEFAULT_LOCALE).containsKey(key);
    }

    /** A plain value, or {@code @key} rendered in {@code locale} (section labels of the edition-2 routes). */
    public String text(String value, String locale) {
        return value != null && value.startsWith("@") ? render(value.substring(1), locale, Map.of()) : value;
    }

    public String title(String textKey, String locale, Map<String, String> params) {
        return render(textKey + ".title", locale, params);
    }

    public String message(String textKey, String locale, Map<String, String> params) {
        return render(textKey + ".message", locale, params);
    }

    /** Renders {@code key}; unknown key → the key itself (visible in tests, never an exception at runtime). */
    public String render(String key, String locale, Map<String, String> params) {
        String pattern = bundles.get(normalize(locale)).getProperty(key);
        if (pattern == null) {
            pattern = bundles.get(DEFAULT_LOCALE).getProperty(key, key);
        }
        Matcher m = PLACEHOLDER.matcher(pattern);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = params == null ? null : params.get(m.group(1));
            if (value != null && value.startsWith("@")) {
                value = render(value.substring(1), locale, Map.of());
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(out);
        return out.toString().replaceAll(" {2,}", " ").trim();
    }

    private static Properties load(String resource) {
        Properties p = new Properties();
        try (InputStream in = NotificationTemplates.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing notification templates " + resource);
            }
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return p;
    }
}
