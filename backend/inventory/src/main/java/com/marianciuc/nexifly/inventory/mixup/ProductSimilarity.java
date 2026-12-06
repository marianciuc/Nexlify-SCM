package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.moderation.Similarity;
import org.springframework.stereotype.Component;

/**
 * Similarity of two products that may be mixed up in a warehouse: the weighted share of the features both products
 * HAVE, {@code sum(w * s) / sum(w)} over the present features only (a missing value is not evidence against). Name
 * (trigram similarity of the normalised names, 0.35) is always present; group or brand (0.25) when both products have
 * a group or both have a brand (1 on a match); GTIN manufacturer prefix (first 7 digits, 0.15) when both GTINs have at
 * least 7 digits; neighbouring location (0.10) when both batches lie in a NON-default location (a facts value
 * {@code locationCode == null} means no usable location: blank or the warehouse's default one); unit cost within 20 %
 * (0.15) when both costs are positive. The name must also reach {@code inventory.mixup.name-floor}
 * ({@link #pairScore}), a rule every hint source applies.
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
        double name = w.name();
        double sum = name * jaccard(a.trigrams(), b.trigrams());
        double total = name;
        if (!a.group().isEmpty() && !b.group().isEmpty() || !a.brand().isEmpty() && !b.brand().isEmpty()) {
            total += w.groupOrBrand();
            if (!a.group().isEmpty() && a.group().equals(b.group()) || !a.brand().isEmpty() && a.brand().equals(b.brand())) {
                sum += w.groupOrBrand();
            }
        }
        if (!a.gtinPrefix().isEmpty() && !b.gtinPrefix().isEmpty()) {
            total += w.gtinPrefix();
            if (a.gtinPrefix().equals(b.gtinPrefix())) {
                sum += w.gtinPrefix();
            }
        }
        if (!a.location().isEmpty() && !b.location().isEmpty()) {
            total += w.location();
            if (adjacent(a.location(), b.location())) {
                sum += w.location();
            }
        }
        if (a.cost() != null && b.cost() != null && a.cost().signum() > 0 && b.cost().signum() > 0) {
            total += w.cost();
            if (costClose(a.cost(), b.cost())) {
                sum += w.cost();
            }
        }
        return Math.min(1.0, sum / total);
    }

    /**
     * The score of a pair that may become a hint: -1 when the names are too different (below the name floor), else the
     * score plus {@code bonus} (a remembered manual fix), capped at 1.0; -1 when that is under the pair threshold.
     */
    double pairScore(Prepared a, Prepared b, double bonus) {
        if (jaccard(a.trigrams(), b.trigrams()) < props.nameFloor() - 1e-9) {
            return -1;
        }
        double s = Math.min(1.0, score(a, b) + bonus);
        return s >= props.pairThreshold() - 1e-9 ? s : -1;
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
