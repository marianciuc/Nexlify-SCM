package com.marianciuc.nexifly.billing.subscription;

import java.util.List;

/** HTTP shapes of the plan payment (owned here so no service depends on the web package). */
public final class SubscriptionViews {

    private SubscriptionViews() {
    }

    /** users → billing: a validated plan change that needs payment ({@code amountPln} from the plan catalogue). */
    public record CreateCheckout(@jakarta.validation.constraints.NotNull java.util.UUID companyId,
                                 @jakarta.validation.constraints.NotBlank String plan,
                                 List<String> modules,
                                 @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Pattern(regexp = "\\d+(\\.\\d{1,2})?") String amountPln,
                                 @jakarta.validation.constraints.NotBlank String planName,
                                 String payerEmail, java.util.UUID createdBy) {
    }

    /** {@code status}: PENDING | ACTIVE | PAST_DUE | CANCELED | FAILED | EXPIRED; {@code simulation}: the fake gateway pays on the stand. */
    public record CheckoutView(String id, String plan, List<String> modules, String amount, String status, String url,
                               boolean simulation, String failureCode, String periodEnd, String createdAt) {
    }

    public record SimulateInput(@jakarta.validation.constraints.NotBlank
                                @jakarta.validation.constraints.Pattern(regexp = "success|failed|cancelled") String outcome) {
    }
}
