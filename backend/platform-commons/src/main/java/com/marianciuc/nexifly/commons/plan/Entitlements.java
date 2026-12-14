package com.marianciuc.nexifly.commons.plan;

import java.util.Set;

/** What a company may use under its plan. A {@code null} limit means unlimited. */
public record Entitlements(Plan plan, Set<PlanModule> modules, Set<PlanFeature> features,
                           Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth) {

    public Entitlements {
        modules = modules == null ? Set.of() : Set.copyOf(modules);
        features = features == null ? Set.of() : Set.copyOf(features);
    }

    public static Entitlements startDefaults() {
        return new Entitlements(Plan.START, Set.of(), Set.of(), 1, 1, 50);
    }

    public boolean has(PlanModule m) {
        return modules.contains(m);
    }

    public boolean has(PlanFeature f) {
        return features.contains(f);
    }

    /** Limit value; {@code null} = unlimited. */
    public Integer max(PlanLimit limit) {
        return switch (limit) {
            case WAREHOUSES -> maxWarehouses;
            case USERS -> maxUsers;
            case DOCUMENTS_PER_MONTH -> maxDocumentsPerMonth;
        };
    }

    public void requireFeature(PlanFeature f) {
        if (!has(f)) {
            throw PlanErrors.featureNotInPlan(f);
        }
    }

    public void requireModule(PlanModule m) {
        if (!has(m)) {
            throw PlanErrors.moduleNotEnabled(m);
        }
    }

    /** Throws PLAN_LIMIT_EXCEEDED when max != null and current >= max. {@code current} is the count BEFORE creation. */
    public void requireRoom(PlanLimit limit, long current) {
        Integer max = max(limit);
        if (max != null && current >= max) {
            throw PlanErrors.limitExceeded(limit, max, current);
        }
    }
}
