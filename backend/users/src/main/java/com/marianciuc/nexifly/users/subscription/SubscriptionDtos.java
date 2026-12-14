package com.marianciuc.nexifly.users.subscription;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import jakarta.validation.constraints.NotNull;

/** HTTP shapes of the plan catalogue and the company subscription (WS-0). A {@code null} limit = unlimited. */
public final class SubscriptionDtos {

    private SubscriptionDtos() {
    }

    public record PlanItem(Plan code, int pricePln, Integer maxWarehouses, Integer maxUsers,
                           Integer maxDocumentsPerMonth, List<PlanFeature> features) {
    }

    public record ModuleItem(PlanModule code, boolean available, String pricing, Integer pricePlnPerVehicle) {
    }

    public record Catalog(List<PlanItem> plans, List<ModuleItem> modules) {
    }

    public record SubscriptionView(Plan plan, List<PlanModule> modules, List<PlanFeature> features,
                                   Integer maxWarehouses, Integer maxUsers, Integer maxDocumentsPerMonth,
                                   long usedUsers, Instant changedAt, TransportView transport) {
    }

    /** TRANSPORT usage line: vehicles x per-vehicle price (display only until WS-8); both null while logistic is unreachable. */
    public record TransportView(Long activeVehicles, Long monthlyPln) {
    }

    /** Plan change that has to be paid; the plan is activated only after the provider confirms the payment. */
    public record CheckoutRequest(@NotNull Plan plan, Set<PlanModule> modules) {
    }

    public record CancelOutcome(boolean applied, String reason) {
    }

    public record CheckoutResponse(String checkoutId, String url, String amountPln, boolean simulation) {
    }

    /** {@code modules} absent / {@code null} = keep the company's current modules; {@code []} = no modules. */
    public record ChangeSubscription(@NotNull Plan plan, Set<PlanModule> modules) {
    }
}
