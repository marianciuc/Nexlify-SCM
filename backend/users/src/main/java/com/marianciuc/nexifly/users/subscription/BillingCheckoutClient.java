package com.marianciuc.nexifly.users.subscription;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Creates the plan payment at billing ({@code POST /api/v1/internal/billing/subscription-checkouts}), system identity. */
@Component
public class BillingCheckoutClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BillingCheckoutClient.class);

    private final RestClient http;

    @Autowired
    public BillingCheckoutClient(InternalRestClients clients, SubscriptionPaymentProperties props) {
        this(clients.forServiceAsSystem(props.billingUrl()));
    }

    BillingCheckoutClient(RestClient http) {
        this.http = http;
    }

    public record Request(UUID companyId, String plan, List<String> modules, String amountPln, String planName,
                          String payerEmail, UUID createdBy) {
    }

    /** {@code url}: where the buyer pays (provider page, or the stand's simulated page with the fake gateway). */
    public record Created(String id, String url, String amount, boolean simulation) {
    }

    public Created create(Request request) {
        try {
            Created created = http.post().uri("/api/v1/internal/billing/subscription-checkouts").body(request)
                    .retrieve().body(Created.class);
            if (created == null || created.id() == null) {
                throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE,
                        "billing returned an empty checkout");
            }
            return created;
        } catch (RestClientException e) {
            log.warn("billing subscription checkout failed for company {}", request.companyId(), e);
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, "billing is unavailable");
        }
    }
}
