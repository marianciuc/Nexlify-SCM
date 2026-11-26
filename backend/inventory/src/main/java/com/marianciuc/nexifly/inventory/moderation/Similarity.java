package com.marianciuc.nexifly.inventory.moderation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Product similarity of the matching pipeline (vault 33 §4.1–4.2, ADR-026):
 * {@code score = 0.45·name + 0.20·brand + 0.25·attrs + 0.10·category}.
 * <ul>
 *   <li>name — pg_trgm-compatible trigram similarity of normalised names (lower case, no diacritics, units
 *   unified: {@code 5000 ml → 5 l}, {@code 2,4kg → 2.4 kg}, {@code 23 µm/mic → 23 um}, stop words dropped,
 *   brand aliases replaced by the canonical brand);</li>
 *   <li>brand — 1 equal (after aliases), 0.5 one side empty, 0 different;</li>
 *   <li>attrs — numeric attributes (capacity in litres, pH) match within 2 %; when no attribute is filled on both
 *   sides the component is left out and the other weights are re-normalised (0.75 → 1);</li>
 *   <li>category — 1 same leaf, 0.5 common parent, 0 otherwise;</li>
 *   <li>hard veto — capacity filled on both sides and differing by more than 10 % → 0.</li>
 * </ul>
 * Deviation from the note: different GTINs do not veto the score — a proposal always carries a GTIN and an equal
 * GTIN is rejected earlier with {@code GTIN_EXISTS}, so the veto would make IN_REVIEW unreachable.
 */
public final class Similarity {

    public static final double W_NAME = 0.45;
    public static final double W_BRAND = 0.20;
    public static final double W_ATTRS = 0.25;
    public static final double W_CATEGORY = 0.10;

    /** ≥ → IN_REVIEW (likely duplicate, moderator decides). */
    public static final double REVIEW = 0.90;
    /** [0.70, 0.90) → provisional + duplicate-pair candidate; below → provisional only. */
    public static final double PAIR = 0.70;

    private static final Set<String> STOP_WORDS = Set.of("szt", "opak", "op", "x", "do", "na", "rozm");
    private static final Pattern NUMBER_UNIT = Pattern.compile("(\\d+(?:\\.\\d+)?) (ml|l|g|kg|cm|mm|m|um)\\b");
    private static final Pattern CAPACITY = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(ml|l|litr\\w*)?",
            Pattern.CASE_INSENSITIVE);

    /** Comparable product features. {@code categoryPath} = ids from the top-level category to the leaf. */
    public record Features(String name, String brand, List<String> categoryPath, BigDecimal capacityL,
                           BigDecimal ph) {
    }

    private Similarity() {
    }

    // ------------------------------------------------------------------ normalisation

    /** Normalised name; {@code aliases} maps a normalised alias phrase to the normalised canonical brand. */
    public static String normalizeName(String raw, Map<String, String> aliases) {
        if (raw == null) {
            return "";
        }
        String s = raw.toLowerCase(Locale.ROOT)
                .replace('ł', 'l')
                .replace("µm", " um").replace("μm", " um")
                .replace("×", " ");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        s = s.replaceAll("(\\d),(\\d)", "$1.$2")
                .replaceAll("(\\d)\\s*(mic|mikr\\w*)\\b", "$1 um")
                .replaceAll("(\\d)([a-z])", "$1 $2")
                .replaceAll("([a-z])(\\d)", "$1 $2")
                .replaceAll("[^a-z0-9.]+", " ")
                .replaceAll("(?<!\\d)\\.|\\.(?!\\d)", " ")
                .replaceAll("\\s+", " ")
                .trim();
        s = convertUnits(s);
        if (aliases != null && !aliases.isEmpty()) {
            String padded = " " + s + " ";
            for (Map.Entry<String, String> alias : aliases.entrySet()) {
                if (!alias.getKey().isBlank()) {
                    padded = padded.replace(" " + alias.getKey() + " ", " " + alias.getValue() + " ");
                }
            }
            s = padded.trim();
        }
        List<String> tokens = new ArrayList<>();
        for (String t : s.split(" ")) {
            if (!t.isBlank() && !STOP_WORDS.contains(t)) {
                tokens.add(t);
            }
        }
        return String.join(" ", tokens);
    }

    /** Plain normalisation used for alias keys and brands (no alias replacement, no unit conversion). */
    public static String normalizeToken(String raw) {
        return normalizeName(raw, Map.of());
    }

    private static String convertUnits(String s) {
        Matcher m = NUMBER_UNIT.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            BigDecimal value = new BigDecimal(m.group(1));
            String unit = m.group(2);
            switch (unit) {
                case "ml" -> {
                    value = value.divide(BigDecimal.valueOf(1000), 6, RoundingMode.HALF_UP);
                    unit = "l";
                }
                case "g" -> {
                    value = value.divide(BigDecimal.valueOf(1000), 6, RoundingMode.HALF_UP);
                    unit = "kg";
                }
                case "cm" -> {
                    value = value.multiply(BigDecimal.TEN);
                    unit = "mm";
                }
                default -> {
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(plain(value) + " " + unit));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String plain(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    /** Capacity in litres from "5 l", "5000 ml", "0,75", "10" (bare numbers are litres); null if unknown. */
    public static BigDecimal capacityLitres(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Matcher m = CAPACITY.matcher(raw.trim());
        if (!m.find()) {
            return null;
        }
        BigDecimal value = new BigDecimal(m.group(1).replace(',', '.'));
        String unit = m.group(2) == null ? "l" : m.group(2).toLowerCase(Locale.ROOT);
        if (unit.equals("ml")) {
            value = value.divide(BigDecimal.valueOf(1000), 6, RoundingMode.HALF_UP);
        }
        return value.stripTrailingZeros();
    }

    /** Decimal from "12,5" / "12.5"; null when not a number. */
    public static BigDecimal decimalOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(raw.trim().replace(" ", "").replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ components

    /** pg_trgm trigrams: every word padded with two leading spaces and one trailing space. */
    public static Set<String> trigrams(String normalized) {
        Set<String> result = new HashSet<>();
        if (normalized == null) {
            return result;
        }
        for (String word : normalized.split(" ")) {
            if (word.isBlank()) {
                continue;
            }
            String padded = "  " + word + " ";
            for (int i = 0; i + 3 <= padded.length(); i++) {
                result.add(padded.substring(i, i + 3));
            }
        }
        return result;
    }

    /** pg_trgm {@code similarity()}: |A ∩ B| / |A ∪ B| of the trigram sets. */
    public static double trigram(String a, String b) {
        Set<String> ta = trigrams(a);
        Set<String> tb = trigrams(b);
        if (ta.isEmpty() || tb.isEmpty()) {
            return 0;
        }
        Set<String> inter = new HashSet<>(ta);
        inter.retainAll(tb);
        int union = ta.size() + tb.size() - inter.size();
        return (double) inter.size() / union;
    }

    public static double brand(String a, String b, UnaryOperator<String> canonical) {
        String ca = a == null || a.isBlank() ? "" : canonical.apply(normalizeToken(a));
        String cb = b == null || b.isBlank() ? "" : canonical.apply(normalizeToken(b));
        if (ca.isEmpty() || cb.isEmpty()) {
            return 0.5;
        }
        return ca.equals(cb) ? 1 : 0;
    }

    public static double category(List<String> a, List<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        if (a.getLast().equals(b.getLast())) {
            return 1;
        }
        String parentA = a.size() > 1 ? a.get(a.size() - 2) : a.getLast();
        String parentB = b.size() > 1 ? b.get(b.size() - 2) : b.getLast();
        return parentA.equals(parentB) || a.contains(b.getLast()) || b.contains(a.getLast()) ? 0.5 : 0;
    }

    /** Weighted share of matching numeric attributes filled on both sides; null when none is comparable. */
    public static Double attributes(Features a, Features b) {
        int compared = 0;
        int matched = 0;
        if (a.capacityL() != null && b.capacityL() != null) {
            compared++;
            matched += within(a.capacityL(), b.capacityL(), 0.02) ? 1 : 0;
        }
        if (a.ph() != null && b.ph() != null) {
            compared++;
            matched += within(a.ph(), b.ph(), 0.02) ? 1 : 0;
        }
        return compared == 0 ? null : (double) matched / compared;
    }

    /** Hard veto: capacity on both sides differing by more than 10 % (25 kg vs 5 kg are different products). */
    public static boolean vetoed(Features a, Features b) {
        return a.capacityL() != null && b.capacityL() != null && !within(a.capacityL(), b.capacityL(), 0.10);
    }

    static boolean within(BigDecimal a, BigDecimal b, double tolerance) {
        double x = a.doubleValue();
        double y = b.doubleValue();
        double max = Math.max(Math.abs(x), Math.abs(y));
        return max == 0 || Math.abs(x - y) / max <= tolerance + 1e-9;
    }

    /** Full score in [0, 1], two decimals. {@code aliases}: normalised alias → normalised canonical brand. */
    public static double score(Features a, Features b, Map<String, String> aliases) {
        if (vetoed(a, b)) {
            return 0;
        }
        UnaryOperator<String> canonical = s -> aliases == null ? s : aliases.getOrDefault(s, s);
        double name = trigram(normalizeName(a.name(), aliases), normalizeName(b.name(), aliases));
        double brand = brand(a.brand(), b.brand(), canonical);
        double category = category(a.categoryPath(), b.categoryPath());
        Double attrs = attributes(a, b);
        double score = attrs == null
                ? (W_NAME * name + W_BRAND * brand + W_CATEGORY * category) / (W_NAME + W_BRAND + W_CATEGORY)
                : W_NAME * name + W_BRAND * brand + W_ATTRS * attrs + W_CATEGORY * category;
        return round2(score);
    }

    /** Name-only score (search by text without other features). */
    public static double nameScore(String query, String name, Map<String, String> aliases) {
        return round2(trigram(normalizeName(query, aliases), normalizeName(name, aliases)));
    }

    public static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
