package com.marianciuc.nexifly.inventory.mixup;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.inventory.mixup.PairFinder.Net;
import com.marianciuc.nexifly.inventory.mixup.ProductSimilarity.ProductFacts;
import org.junit.jupiter.api.Test;

class PairFinderTest {

    static MixupProperties props(int perShortage, int maxDifferences) {
        MixupProperties d = MixupProperties.defaults();
        return new MixupProperties(d.weights(), d.pairThreshold(), d.quantityRatio(), d.costTolerance(), d.idleDays(),
                d.soonDays(), d.lookbackDays(), d.usageWindowDays(), d.usageRatio(), d.usageSumTolerance(),
                d.usageMinQty(), d.stocktakeDays(), d.cooldownDays(), d.candidateLimit(), d.maxHintsPerProduct(),
                d.memoryBonus(), d.refusalRetentionDays(), perShortage, maxDifferences, d.movementMinNameSimilarity(),
                d.movementMaxHintsPerProduct(), d.manualCompensationMaxLines());
    }

    final Map<UUID, Net> shortages = new LinkedHashMap<>();
    final Map<UUID, Net> surpluses = new LinkedHashMap<>();
    final Map<UUID, ProductFacts> facts = new HashMap<>();

    UUID add(Map<UUID, Net> side, String name, String group, int qty) {
        UUID id = UUID.randomUUID();
        side.put(id, new Net(id, qty, "A-01", BigDecimal.ONE));
        facts.put(id, new ProductFacts(id, name, group, null, null, "A-01", BigDecimal.ONE));
        return id;
    }

    PairFinder finder(MixupProperties p) {
        return new PairFinder(new ProductSimilarity(p), p);
    }

    @Test
    void pairsSimilarProductsOfComparableQuantity() {
        UUID x = add(shortages, "Taśma pakowa 48mm brąz", "Taśmy", 4);
        UUID y = add(surpluses, "Taśma pakowa 48mm przezr.", "Taśmy", 5);
        add(surpluses, "Taśma pakowa 48mm biała", "Taśmy", 40);
        var found = finder(props(50, 2000)).find(shortages, surpluses, facts);
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().shortage().productId()).isEqualTo(x);
        assertThat(found.getFirst().surplus().productId()).isEqualTo(y);
    }

    @Test
    void perShortageCandidateCapKeepsTheRelatedOnesFirst() {
        UUID x = add(shortages, "Taśma pakowa 48mm brąz", "Taśmy", 10);
        UUID related = add(surpluses, "Taśma pakowa 48mm przezr.", "Taśmy", 10);
        for (int i = 0; i < 30; i++) {
            add(surpluses, "Rękawice nitrylowe " + i, "Rękawice", 10);
        }
        var found = finder(props(3, 2000)).find(shortages, surpluses, facts);
        assertThat(found).extracting(c -> c.surplus().productId()).contains(related);
        assertThat(found).allMatch(c -> c.shortage().productId().equals(x));
    }

    @Test
    void differencesBeyondTheHardCapAreLeftOutNotAnError() {
        UUID small = add(shortages, "Taśma pakowa 48mm brąz", "Taśmy", 1);
        UUID big = add(shortages, "Taśma pakowa 48mm biała", "Taśmy", 100);
        add(surpluses, "Taśma pakowa 48mm przezr.", "Taśmy", 1);
        add(surpluses, "Taśma pakowa 48mm szara", "Taśmy", 100);
        var found = finder(props(50, 1)).find(shortages, surpluses, facts); // one largest difference per side
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().shortage().productId()).isEqualTo(big);
        assertThat(small).isNotNull();
        assertThat(finder(props(50, 2000)).find(shortages, surpluses, facts)).hasSize(2);
    }

    @Test
    void atMostThreeHintsPerProduct() {
        UUID x = add(shortages, "Taśma pakowa 48mm brąz", "Taśmy", 10);
        for (int i = 0; i < 6; i++) {
            add(surpluses, "Taśma pakowa 48mm wariant " + i, "Taśmy", 10);
        }
        assertThat(finder(props(50, 2000)).find(shortages, surpluses, facts)).hasSize(3)
                .allMatch(c -> c.shortage().productId().equals(x));
        assertThat(List.of()).isEmpty();
    }
}
