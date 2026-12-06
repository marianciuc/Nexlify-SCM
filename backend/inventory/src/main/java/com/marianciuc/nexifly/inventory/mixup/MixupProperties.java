package com.marianciuc.nexifly.inventory.mixup;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code inventory.mixup.*}: weights and thresholds of the product similarity and of the hint rules.
 * {@code idleDays} and {@code soonDays} belong to the rules that watch issues and receipts (not the stocktake rule).
 */
@ConfigurationProperties(prefix = "inventory.mixup")
public record MixupProperties(Weights weights, Double pairThreshold, Double quantityRatio, Double costTolerance,
                              Integer idleDays, Integer soonDays) {

    public MixupProperties {
        weights = weights == null ? new Weights(null, null, null, null, null) : weights;
        pairThreshold = pairThreshold == null ? 0.50 : pairThreshold;
        quantityRatio = quantityRatio == null ? 0.50 : quantityRatio;
        costTolerance = costTolerance == null ? 0.20 : costTolerance;
        idleDays = idleDays == null ? 14 : idleDays;
        soonDays = soonDays == null ? 3 : soonDays;
    }

    public static MixupProperties defaults() {
        return new MixupProperties(null, null, null, null, null, null);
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
