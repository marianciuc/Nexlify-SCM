package com.marianciuc.nexifly.inventory.partner;

import java.util.List;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.IntegrationLookup;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.IntegrationRecord;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.IntegrationResult;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.LookupRequest;
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.RegistryLookupResult;

/**
 * {@link RegistryLookupClient} over HTTP to integration with the system identity ({@code forServiceAsSystem}): the
 * lookup is not tied to the caller's JWT. Name and address come from the first FOUND registry that carries them, the
 * VAT status from the white list.
 */
@Component
public class HttpRegistryLookupClient implements RegistryLookupClient {

    private static final Logger log = LoggerFactory.getLogger(HttpRegistryLookupClient.class);
    private static final String WHITE_LIST = "VAT_WHITELIST";

    private final RestClient http;

    @Autowired
    public HttpRegistryLookupClient(InternalRestClients clients, InventoryProperties props) {
        this(clients.forServiceAsSystem(props.integrationUrl()));
    }

    HttpRegistryLookupClient(RestClient http) {
        this.http = http;
    }

    @Override
    public RegistryLookupResult lookup(String nip) {
        IntegrationLookup answer;
        try {
            answer = http.post().uri("/api/v1/integration/registry-lookups")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new LookupRequest(nip))
                    .retrieve()
                    .body(IntegrationLookup.class);
        } catch (RestClientException | IllegalStateException e) {
            // IllegalStateException: no system token (client secret missing / Keycloak refused)
            log.info("registry lookup unavailable: {}", e.getMessage());
            return RegistryLookupResult.unavailable();
        }
        return answer == null ? RegistryLookupResult.unavailable() : merge(answer);
    }

    static RegistryLookupResult merge(IntegrationLookup answer) {
        List<IntegrationResult> results = answer.results() == null ? List.of() : answer.results();
        List<IntegrationResult> found = results.stream().filter(r -> RegistryDtos.FOUND.equals(r.status())).toList();
        if (found.isEmpty()) {
            // nothing found: NOT_FOUND when some registry answered "no such NIP", UNAVAILABLE when none answered
            boolean anyNotFound = results.stream().anyMatch(r -> RegistryDtos.NOT_FOUND.equals(r.status()));
            if (!anyNotFound) {
                return RegistryLookupResult.unavailable();
            }
            return new RegistryLookupResult(RegistryDtos.NOT_FOUND, answer.mode(), null, null, null, null, null, null,
                    null);
        }
        IntegrationRecord address = first(found, r -> r.address() != null
                && (notBlank(r.address().street()) || notBlank(r.address().city())) ? r : null);
        String street = null;
        String postal = null;
        String city = null;
        if (address != null) {
            street = clean(address.address().street());
            postal = clean(address.address().postalCode());
            city = clean(address.address().city());
        }
        String name = value(found, IntegrationRecord::legalName, null);
        String regon = value(found, IntegrationRecord::regon, null);
        String krs = value(found, IntegrationRecord::krs, null);
        String vat = value(found, IntegrationRecord::vatStatus, WHITE_LIST);
        return new RegistryLookupResult(RegistryDtos.FOUND, answer.mode(), name, street, postal, city, regon, krs, vat);
    }

    private static IntegrationRecord first(List<IntegrationResult> found,
                                           Function<IntegrationRecord, IntegrationRecord> pick) {
        for (IntegrationResult r : found) {
            if (r.record() != null && pick.apply(r.record()) != null) {
                return r.record();
            }
        }
        return null;
    }

    /** First non-blank value over the FOUND results; {@code onlyFrom} restricts it to one registry. */
    private static String value(List<IntegrationResult> found, Function<IntegrationRecord, String> field,
                                String onlyFrom) {
        for (IntegrationResult r : found) {
            if (r.record() == null || onlyFrom != null && !onlyFrom.equals(r.registry())) {
                continue;
            }
            String v = clean(field.apply(r.record()));
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
