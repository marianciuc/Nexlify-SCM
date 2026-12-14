package com.marianciuc.nexifly.billing.connect.web;

import com.marianciuc.nexifly.billing.connect.ConnectService;
import com.marianciuc.nexifly.billing.connect.ConnectViews;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seller payments account (WS-8): the caller's own connected account only (tenant = JWT claim). Reading is open to the
 * finance roles of the company; creating / refreshing the account to its admin and finance roles.
 */
@RestController
@RequestMapping("/api/v1/billing/seller/payments/account")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE','SALES_MANAGER')")
public class ConnectController {

    private final ConnectService service;

    @GetMapping
    public ConnectViews.AccountStatus status() {
        return service.status();
    }

    /** Creates the account on first call and returns a new single-use onboarding URL. */
    @PostMapping("/onboarding")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')")
    public ConnectViews.OnboardingLink onboarding() {
        return service.onboarding();
    }

    @PostMapping("/refresh")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')")
    public ConnectViews.AccountStatus refresh() {
        return service.refresh();
    }

    /** Fake gateway only; 404 with a real provider. */
    @PostMapping("/simulate")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','COMPANY_FINANCE')")
    public ConnectViews.AccountStatus simulate() {
        return service.simulate();
    }
}
