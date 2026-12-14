package com.marianciuc.nexifly.billing.subscription.web;

import java.util.UUID;

import com.marianciuc.nexifly.billing.subscription.SubscriptionCheckoutService;
import com.marianciuc.nexifly.billing.subscription.SubscriptionViews;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Plan payments (WS-8). The company-facing reads are scoped to the JWT company; creating a checkout is a service call from
 * users (system identity) for a plan change users validated.
 */
@RestController
@RequiredArgsConstructor
public class SubscriptionPaymentController {

    private final SubscriptionCheckoutService service;

    @PostMapping("/api/v1/internal/billing/subscription-checkouts")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public ResponseEntity<SubscriptionViews.CheckoutView> create(@Valid @RequestBody SubscriptionViews.CreateCheckout body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body));
    }

    /** The company's latest plan payment (PAST_DUE etc.); 204 when it never paid. */
    @GetMapping("/api/v1/billing/subscription/status")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<SubscriptionViews.CheckoutView> status() {
        SubscriptionViews.CheckoutView latest = service.latest();
        return latest == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(latest);
    }

    @GetMapping("/api/v1/billing/subscription/checkouts/{id}")
    @PreAuthorize("isAuthenticated()")
    public SubscriptionViews.CheckoutView get(@PathVariable UUID id) {
        return service.get(id);
    }

    /** Fake gateway only; 404 with a real provider. */
    @PostMapping("/api/v1/billing/subscription/checkouts/{id}/simulate")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public SubscriptionViews.CheckoutView simulate(@PathVariable UUID id, @Valid @RequestBody SubscriptionViews.SimulateInput body) {
        return service.simulate(id, body.outcome());
    }
}
