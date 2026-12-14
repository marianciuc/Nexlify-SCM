package com.marianciuc.nexifly.users.subscription;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.ChangeSubscription;
import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.SubscriptionView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The subscription of the caller's own company (tenant = JWT claim); any employee reads, COMPANY_ADMIN changes. */
@RestController
@RequestMapping("/api/v1/companies/me/subscription")
@PreAuthorize("isAuthenticated()")
public class SubscriptionController {

    private final SubscriptionService subscriptions;

    public SubscriptionController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @GetMapping
    public SubscriptionView get() {
        return subscriptions.view(TenantContext.requireCompanyId());
    }

    /**
     * WS-8: pay for a more expensive plan. Returns the provider's payment page; the plan changes only after the payment is
     * confirmed (webhook), never on the redirect back.
     */
    @PostMapping("/checkout")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public SubscriptionDtos.CheckoutResponse checkout(@Valid @RequestBody SubscriptionDtos.CheckoutRequest body) {
        CurrentUser user = TenantContext.require();
        return subscriptions.checkout(user.companyId(), body.plan(), body.modules(), user.email(), user.userId());
    }

    /** Downgrades are checked against current usage (409 PLAN_DOWNGRADE_BLOCKED); no {@code modules} = keep them. */
    @PutMapping
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public SubscriptionView change(@Valid @RequestBody ChangeSubscription body) {
        return subscriptions.changeAndView(TenantContext.requireCompanyId(), body.plan(), body.modules(), false);
    }
}
