package com.marianciuc.nexifly.billing.connect;

import java.math.BigDecimal;
import java.util.List;

/** HTTP shapes of the seller payments screen (connect-owned so that no service depends on the web package). */
public final class ConnectViews {

    private ConnectViews() {
    }

    /**
     * @param status      NOT_CREATED | PENDING (details not submitted) | RESTRICTED (submitted, capability not active) | ACTIVE
     * @param simulation  the gateway is the fake one: {@code POST …/account/simulate} completes onboarding
     * @param pendingTransfers transfers waiting for the account, with their sum
     */
    public record AccountStatus(String status, String gateway, String accountId, boolean detailsSubmitted,
                                boolean chargesEnabled, boolean payoutsEnabled, boolean transfersEnabled,
                                List<String> requirementsDue, String disabledReason, boolean simulation,
                                long pendingTransfers, String pendingAmount) {
    }

    public record OnboardingLink(String url) {
    }

    static AccountStatus notCreated(String gateway, boolean simulation) {
        return new AccountStatus("NOT_CREATED", gateway, null, false, false, false, false, List.of(), null, simulation, 0,
                BigDecimal.ZERO.setScale(2).toPlainString());
    }
}
