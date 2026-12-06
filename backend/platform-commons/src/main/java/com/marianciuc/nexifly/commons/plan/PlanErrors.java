package com.marianciuc.nexifly.commons.plan;

import com.marianciuc.nexifly.commons.error.DomainException;
import org.springframework.http.HttpStatus;

/** Error codes and factories for plan restrictions (HTTP 402). */
public final class PlanErrors {

    public static final String PLAN_LIMIT_EXCEEDED = "PLAN_LIMIT_EXCEEDED";
    public static final String FEATURE_NOT_IN_PLAN = "FEATURE_NOT_IN_PLAN";
    public static final String MODULE_NOT_ENABLED = "MODULE_NOT_ENABLED";
    public static final String PLAN_DOWNGRADE_BLOCKED = "PLAN_DOWNGRADE_BLOCKED";
    public static final String MODULE_NOT_AVAILABLE = "MODULE_NOT_AVAILABLE";

    private PlanErrors() {
    }

    public static DomainException limitExceeded(PlanLimit limit, int max, long current) {
        return new DomainException(PLAN_LIMIT_EXCEEDED, HttpStatus.PAYMENT_REQUIRED,
                "Plan limit " + limit + " reached (" + current + " of " + max + ")")
                .withProperty("limit", limit.name())
                .withProperty("max", max)
                .withProperty("current", current);
    }

    public static DomainException featureNotInPlan(PlanFeature f) {
        return new DomainException(FEATURE_NOT_IN_PLAN, HttpStatus.PAYMENT_REQUIRED,
                "Feature " + f + " is not included in the current plan")
                .withProperty("feature", f.name());
    }

    public static DomainException moduleNotEnabled(PlanModule m) {
        return new DomainException(MODULE_NOT_ENABLED, HttpStatus.PAYMENT_REQUIRED,
                "Module " + m + " is not enabled for this company")
                .withProperty("module", m.name());
    }
}
