package com.marianciuc.nexifly.billing.financing;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** HTTP shapes of deferred payments (amounts are decimal strings). */
public final class FinancingViews {

    private FinancingViews() {
    }

    public record Term(int termDays, String feePct, String feeAmount, String dueAt) {
    }

    /**
     * @param eligible  the partner would approve {@code amount}; otherwise {@code reason}
     * @param simulated always true while only the simulated partner exists (the UI says so)
     */
    public record Offer(boolean eligible, String reason, String amount, String creditLimit, String available, String tier,
                        List<Term> terms, boolean simulated) {
    }

    public record CreateAgreement(@NotBlank String orderId, @NotNull @Pattern(regexp = "14|30") String termDays) {
    }

    /** {@code overdue}: OVERDUE or ACTIVE past {@code dueAt}; {@code sellerPayout} is what the seller received. */
    public record AgreementView(String id, String orderId, String orderNumber, String buyer, String seller, String amount,
                                int termDays, String feePct, String feeAmount, String sellerPayout, String status,
                                String partner, String createdAt, String dueAt, String overdueAt, String repaidAt,
                                boolean simulated, String repaymentUrl, boolean repaymentSimulation) {
    }
}
