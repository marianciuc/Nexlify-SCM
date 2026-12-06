package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.moderation.Similarity;
import org.springframework.stereotype.Component;

/**
 * Similarity of two products that may be mixed up in a warehouse: 0.25 same group or brand, 0.35 name (trigram
 * similarity of the normalised names, as the catalogue matching), 0.15 same GTIN manufacturer prefix (first 7 digits),
 * 0.10 neighbouring location, 0.15 unit cost within 20 %. A feature with a missing value scores 0.
 */
@Component
public class ProductSimilarity {

    /** What the score looks at; every field may be missing. */
    public record ProductFacts(UUID id, String name, String groupName, String brand, String gtin, String locationCode,
                               BigDecimal unitCost) {
    }

    /** Facts prepared once per product: normalised text and trigrams are not recomputed for every pair. */
    record Prepared(String group, String brand, Set<String> trigrams, String gtinPrefix, String location,
                    BigDecimal cost, String firstWord) {
    }

    private static final int GTIN_PREFIX = 7;

    private final MixupProperties props;

    public ProductSimilarity(MixupProperties props) {
        this.props = props;
    }

    public double score(ProductFacts a, ProductFacts b) {
        return score(prepare(a), prepare(b));
    }

    Prepared prepare(ProductFacts f) {
        String gtin = f.gtin() == null ? "" : f.gtin().trim();
        String name = Similarity.normalizeName(f.name(), Map.of());
        return new Prepared(token(f.groupName()), token(f.brand()), Similarity.trigrams(name),
                gtin.length() >= GTIN_PREFIX ? gtin.substring(0, GTIN_PREFIX) : "",
                f.locationCode() == null ? "" : f.locationCode().trim(), f.unitCost(),
                name.isEmpty() ? "" : name.split(" ")[0]);
    }

    double score(Prepared a, Prepared b) {
        MixupProperties.Weights w = props.weights();
        double score = 0;
        if (!a.group().isEmpty() && a.group().equals(b.group()) || !a.brand().isEmpty() && a.brand().equals(b.brand())) {
            score += w.groupOrBrand();
        }
        score += w.name() * jaccard(a.trigrams(), b.trigrams());
        if (!a.gtinPrefix().isEmpty() && a.gtinPrefix().equals(b.gtinPrefix())) {
            score += w.gtinPrefix();
        }
        if (adjacent(a.location(), b.location())) {
            score += w.location();
        }
        if (costClose(a.cost(), b.cost())) {
            score += w.cost();
        }
        return Math.min(1.0, score);
    }

    /** The name feature alone, 0..1 (Jaccard of the trigram sets; the score weights it by {@code weights.name}). */
    double nameSimilarity(Prepared a, Prepared b) {
        return jaccard(a.trigrams(), b.trigrams());
    }

    /** Same location, or the same code up to the last dash segment ({@code A-01-02} and {@code A-01-03}). */
    public boolean adjacent(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        int da = a.lastIndexOf('-');
        int db = b.lastIndexOf('-');
        return da > 0 && db > 0 && a.substring(0, da).equals(b.substring(0, db));
    }

    /** min/max of the two quantities reaches the configured ratio. */
    public boolean quantityComparable(int a, int b) {
        if (a <= 0 || b <= 0) {
            return false;
        }
        return (double) Math.min(a, b) / Math.max(a, b) >= props.quantityRatio() - 1e-9;
    }

    /** Cheap prefilter before the full score: how many of group, brand, GTIN prefix and first name word agree. */
    int cheap(Prepared a, Prepared b) {
        return (!a.group().isEmpty() && a.group().equals(b.group()) ? 1 : 0)
                + (!a.brand().isEmpty() && a.brand().equals(b.brand()) ? 1 : 0)
                + (!a.gtinPrefix().isEmpty() && a.gtinPrefix().equals(b.gtinPrefix()) ? 1 : 0)
                + (!a.firstWord().isEmpty() && a.firstWord().equals(b.firstWord()) ? 1 : 0);
    }

    double threshold() {
        return props.pairThreshold();
    }

    private boolean costClose(BigDecimal a, BigDecimal b) {
        if (a == null || b == null || a.signum() <= 0 || b.signum() <= 0) {
            return false;
        }
        double x = a.doubleValue();
        double y = b.doubleValue();
        return Math.abs(x - y) / Math.max(x, y) <= props.costTolerance() + 1e-9;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int inter = 0;
        Set<String> small = a.size() <= b.size() ? a : b;
        Set<String> large = small == a ? b : a;
        for (String t : small) {
            if (large.contains(t)) {
                inter++;
            }
        }
        return (double) inter / (a.size() + b.size() - inter);
    }

    private static String token(String raw) {
        return raw == null ? "" : Similarity.normalizeToken(raw);
    }
}
