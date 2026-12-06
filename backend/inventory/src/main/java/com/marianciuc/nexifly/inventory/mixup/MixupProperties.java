package com.marianciuc.nexifly.inventory.mixup;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code inventory.mixup.*}: weights and thresholds of the product similarity and of the hint rules.
 * {@code nameFloor} is the least name similarity (trigram Jaccard) any pair needs, whatever the other features say.
 * {@code idleDays} and {@code soonDays} belong to the rules that watch issues and receipts (not the stocktake rule).
 */
@ConfigurationProperties(prefix = "inventory.mixup")
public record MixupProperties(Weights weights, Double pairThreshold, Double quantityRatio, Double costTolerance,
                              Integer idleDays, Integer soonDays, Integer lookbackDays, Integer usageWindowDays,
                              Double usageRatio, Double usageSumTolerance, Integer usageMinQty, Integer stocktakeDays,
                              Integer cooldownDays, Integer candidateLimit, Integer maxHintsPerProduct,
                              Double memoryBonus, Integer refusalRetentionDays, Integer stocktakeCandidateLimit,
                              Integer stocktakeMaxDifferences, Double nameFloor,
                              Integer movementMaxHintsPerProduct, Integer manualCompensationMaxLines) {

    public MixupProperties {
        weights = weights == null ? new Weights(null, null, null, null, null) : weights;
        pairThreshold = pairThreshold == null ? 0.50 : pairThreshold;
        quantityRatio = quantityRatio == null ? 0.50 : quantityRatio;
        costTolerance = costTolerance == null ? 0.20 : costTolerance;
        idleDays = idleDays == null ? 14 : idleDays;
        soonDays = soonDays == null ? 3 : soonDays;
        lookbackDays = lookbackDays == null ? 14 : lookbackDays;
        usageWindowDays = usageWindowDays == null ? 14 : usageWindowDays;
        usageRatio = usageRatio == null ? 1.5 : usageRatio;
        usageSumTolerance = usageSumTolerance == null ? 0.15 : usageSumTolerance;
        usageMinQty = usageMinQty == null ? 10 : usageMinQty;
        stocktakeDays = stocktakeDays == null ? 60 : stocktakeDays;
        cooldownDays = cooldownDays == null ? 30 : cooldownDays;
        candidateLimit = candidateLimit == null ? 500 : candidateLimit;
        maxHintsPerProduct = maxHintsPerProduct == null ? 3 : maxHintsPerProduct;
        memoryBonus = memoryBonus == null ? 0.15 : memoryBonus;
        refusalRetentionDays = refusalRetentionDays == null ? 90 : refusalRetentionDays;
        stocktakeCandidateLimit = stocktakeCandidateLimit == null ? 50 : stocktakeCandidateLimit;
        stocktakeMaxDifferences = stocktakeMaxDifferences == null ? 2000 : stocktakeMaxDifferences;
        nameFloor = nameFloor == null ? 0.35 : nameFloor;
        movementMaxHintsPerProduct = movementMaxHintsPerProduct == null ? 1 : movementMaxHintsPerProduct;
        manualCompensationMaxLines = manualCompensationMaxLines == null ? 20 : manualCompensationMaxLines;
    }

    public static MixupProperties defaults() {
        return new MixupProperties(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    /** Share of each feature in the similarity score; they add up to 1. */
    public record Weights(Double groupOrBrand, Double name, Double gtinPrefix, Double location, Double cost) {
        public Weights {
            groupOrBrand = groupOrBrand == null ? 0.25 : groupOrBrand;
            name = name == null ? 0.35 : name;
            gtinPrefix = gtinPrefix == null ? 0.15 : gtinPrefix;
            location = location == null ? 0.10 : location;
            cost = cost == null ? 0.15 : cost;
        }
    }
}
