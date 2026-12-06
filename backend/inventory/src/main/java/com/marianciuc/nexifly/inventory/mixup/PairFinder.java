package com.marianciuc.nexifly.inventory.mixup;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.Prepared;
import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.ProductFacts;

/**
 * Pairs the net shortages of a stocktake with its net surpluses. Work is bounded: at most
 * {@code stocktakeMaxDifferences} products per side are considered (the largest differences; the rest is left out
 * silently), surplus products are sorted by quantity so a shortage meets only the window [q/2, 2q], and when that window
 * holds more than {@code stocktakeCandidateLimit} products only the best by the cheap prefilter (shared group, brand,
 * GTIN prefix, first name word, then the closest quantity) get the full score. Worst case
 * {@code maxDifferences x candidateLimit} full scores.
 */
final class PairFinder {

    /** One product's net difference in the stocktake; the first contributing line gives the place and cost. */
    record Net(UUID productId, int qty, String location, BigDecimal unitCost) {
    }

    record Candidate(Net shortage, Net surplus, double score) {
    }

    private final ProductSimilarity similarity;
    private final MixupProperties props;

    PairFinder(ProductSimilarity similarity, MixupProperties props) {
        this.similarity = similarity;
        this.props = props;
    }

    List<Candidate> find(Map<UUID, Net> shortages, Map<UUID, Net> surpluses, Map<UUID, ProductFacts> facts) {
        Map<UUID, Prepared> prepared = new HashMap<>();
        facts.forEach((id, f) -> prepared.put(id, similarity.prepare(f)));
        List<Net> xs = largest(shortages.values(), prepared);
        List<Net> ys = new ArrayList<>(largest(surpluses.values(), prepared));
        ys.sort(Comparator.comparingInt(Net::qty).thenComparing(Net::productId));
        List<Candidate> all = new ArrayList<>();
        for (Net x : xs) {
            int from = firstAtLeast(ys, (int) Math.floor(x.qty() / 2.0));
            List<Net> window = new ArrayList<>();
            for (int i = from; i < ys.size() && ys.get(i).qty() <= 2L * x.qty(); i++) {
                Net y = ys.get(i);
                if (!y.productId().equals(x.productId()) && similarity.quantityComparable(x.qty(), y.qty())) {
                    window.add(y);
                }
            }
            Prepared px = prepared.get(x.productId());
            if (window.size() > props.stocktakeCandidateLimit()) {
                window.sort(Comparator
                        .comparingInt((Net y) -> -similarity.cheap(px, prepared.get(y.productId())))
                        .thenComparingInt(y -> Math.abs(y.qty() - x.qty())).thenComparing(Net::productId));
                window = window.subList(0, props.stocktakeCandidateLimit());
            }
            for (Net y : window) {
                double score = similarity.score(px, prepared.get(y.productId()));
                if (score >= similarity.threshold() - 1e-9) {
                    all.add(new Candidate(x, y, score));
                }
            }
        }
        all.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(c -> c.shortage().productId()).thenComparing(c -> c.surplus().productId()));
        Map<UUID, Integer> perShortage = new HashMap<>();
        Map<UUID, Integer> perSurplus = new HashMap<>();
        List<Candidate> chosen = new ArrayList<>();
        int max = props.maxHintsPerProduct();
        for (Candidate c : all) {
            if (perShortage.getOrDefault(c.shortage().productId(), 0) >= max
                    || perSurplus.getOrDefault(c.surplus().productId(), 0) >= max) {
                continue;
            }
            perShortage.merge(c.shortage().productId(), 1, Integer::sum);
            perSurplus.merge(c.surplus().productId(), 1, Integer::sum);
            chosen.add(c);
        }
        return chosen;
    }

    /** The largest differences with known facts, at most the configured number. */
    private List<Net> largest(Collection<Net> nets, Map<UUID, Prepared> prepared) {
        return nets.stream().filter(n -> prepared.containsKey(n.productId()))
                .sorted(Comparator.comparingInt(Net::qty).reversed().thenComparing(Net::productId))
                .limit(props.stocktakeMaxDifferences()).toList();
    }

    private static int firstAtLeast(List<Net> sorted, int qty) {
        int lo = 0;
        int hi = sorted.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted.get(mid).qty() < qty) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
