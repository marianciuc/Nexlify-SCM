package com.marianciuc.nexifly.commons.plan;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Payload of the CompanyEntitlementsChanged v1 event (topic user-events, aggregate Company, key companyId). */
public record EntitlementsPayload(UUID companyId, long version, String plan, List<String> modules, List<String> features,
                                  Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth) {

    public static final String EVENT_TYPE = "CompanyEntitlementsChanged";

    public static EntitlementsPayload of(UUID companyId, long version, Entitlements e) {
        return new EntitlementsPayload(companyId, version, e.plan().name(),
                e.modules().stream().map(Enum::name).sorted().toList(),
                e.features().stream().map(Enum::name).sorted().toList(),
                e.maxWarehouses(), e.maxUsers(), e.maxDocumentsPerMonth());
    }

    /** Unknown module/feature codes (from a newer producer) are skipped. */
    public Entitlements toEntitlements() {
        return new Entitlements(Plan.valueOf(plan), parse(modules, PlanModule.class), parse(features, PlanFeature.class),
                maxWarehouses, maxUsers, maxDocumentsPerMonth);
    }

    private static <E extends Enum<E>> Set<E> parse(List<String> codes, Class<E> type) {
        Set<E> out = EnumSet.noneOf(type);
        if (codes != null) {
            Function<String, E> lookup = c -> Arrays.stream(type.getEnumConstants())
                    .filter(v -> v.name().equals(c)).findFirst().orElse(null);
            codes.stream().map(lookup).filter(v -> v != null).forEach(out::add);
        }
        return out;
    }
}
