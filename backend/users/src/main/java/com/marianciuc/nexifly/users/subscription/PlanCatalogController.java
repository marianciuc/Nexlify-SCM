package com.marianciuc.nexifly.users.subscription;

import com.marianciuc.nexifly.users.subscription.SubscriptionDtos.Catalog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public plan catalogue (pricing page, registration): no authentication. */
@RestController
public class PlanCatalogController {

    private final SubscriptionService subscriptions;

    public PlanCatalogController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @GetMapping("/api/v1/plans")
    public Catalog plans() {
        return subscriptions.catalog();
    }
}
