package com.marianciuc.nexifly.billing.subscription;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.BillingErrors;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Tells users that a plan was paid / cancelled (system identity). users owns the subscription and applies its own
 * rules (limits, downgrade guard); a failure here is an error of the webhook (Stripe retries) or of the simulation.
 */
@Slf4j
@Component
public class UsersSubscriptionClient {

    public record Activation(UUID companyId, String plan, List<String> modules, String paymentRef) {
    }

    /** {@code applied=false}: users kept the plan (e.g. the downgrade guard blocked the move to START). */
    public record Outcome(boolean applied, String reason) {
    }

    private final RestClient rest;

    public UsersSubscriptionClient(BillingProperties props, InternalRestClients clients) {
        this.rest = clients.forServiceAsSystem(props.users().baseUrl());
    }

    public void activate(Activation activation) {
        try {
            rest.post().uri("/api/v1/internal/users/subscriptions/{companyId}/activate", activation.companyId())
                    .body(new Body(activation.plan(), activation.modules(), activation.paymentRef()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("users activation of {} failed for company {}: {}", activation.plan(), activation.companyId(), e.getMessage());
            throw BillingErrors.gateway("users: plan activation failed");
        }
    }

    public Outcome cancel(UUID companyId, String paymentRef) {
        try {
            Outcome out = rest.post().uri("/api/v1/internal/users/subscriptions/{companyId}/cancel", companyId)
                    .body(new Body(null, null, paymentRef)).retrieve().body(Outcome.class);
            return out == null ? new Outcome(false, "EMPTY_RESPONSE") : out;
        } catch (RestClientException e) {
            log.warn("users cancellation failed for company {}: {}", companyId, e.getMessage());
            throw BillingErrors.gateway("users: plan cancellation failed");
        }
    }

    private record Body(String plan, List<String> modules, String paymentRef) {
    }
}
