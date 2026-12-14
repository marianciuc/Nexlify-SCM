package com.marianciuc.nexifly.users.kyb.registry;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.users.config.KybProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * {@link RegistryGateway} over HTTP to integration with the system identity ({@code forServiceAsSystem}: svc-users =
 * {@code SYSTEM_INTERNAL}, note 37 §7) - also when there is no user (public NIP lookup, schedulers, consumers).
 * {@code Idempotency-Key = caseId} for the first request of a case (note 24 §7).
 */
@Component
public class IntegrationRegistryGateway implements RegistryGateway {

    private static final Logger log = LoggerFactory.getLogger(IntegrationRegistryGateway.class);

    private final RestClient http;

    public IntegrationRegistryGateway(InternalRestClients clients, KybProperties props) {
        this.http = clients.forServiceAsSystem(props.integrationUrl());
    }

    @Override
    public UUID requestChecks(RegistryApi.CheckRequest request) {
        String key = request.rerun() ? request.caseId() + ":" + UUID.randomUUID() : request.caseId().toString();
        try {
            RegistryApi.CheckAccepted accepted = http.post().uri("/api/v1/integration/registry-checks")
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(RegistryApi.CheckAccepted.class);
            if (accepted == null || accepted.checkId() == null) {
                throw new RegistryUnavailable("integration accepted the check without a checkId", null);
            }
            log.info("KYB registry check {} requested from integration for case {} (purpose {}, correlationId {})",
                    accepted.checkId(), request.caseId(), request.purpose(), CorrelationId.current().orElse(null));
            return accepted.checkId();
        } catch (RestClientException e) {
            throw new RegistryUnavailable("integration registry-checks failed: " + e.getMessage(), e);
        }
    }

    @Override
    public RegistryApi.Lookup lookup(String nip, String iban) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nip", nip);
        if (iban != null && !iban.isBlank()) {
            body.put("iban", iban);
        }
        try {
            RegistryApi.Lookup lookup = http.post().uri("/api/v1/integration/registry-lookups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(RegistryApi.Lookup.class);
            if (lookup == null) {
                throw new RegistryUnavailable("integration returned an empty registry lookup", null);
            }
            return lookup;
        } catch (RestClientException e) {
            throw new RegistryUnavailable("integration registry-lookups failed: " + e.getMessage(), e);
        }
    }
}
