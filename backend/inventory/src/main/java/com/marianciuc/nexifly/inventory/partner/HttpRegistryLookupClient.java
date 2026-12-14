package com.marianciuc.nexifly.inventory.partner;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
import com.marianciuc.nexifly.inventory.partner.RegistryDtos.IntegrationAddress;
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
            log.warn("registry lookup unavailable: {}: {}", e.getClass().getSimpleName(), e.getMessage());
            return RegistryLookupResult.unavailable();
        }
        return answer == null ? RegistryLookupResult.unavailable() : merge(answer);
    }

    static RegistryLookupResult merge(IntegrationLookup answer) {
        List<IntegrationResult> results = answer.results() == null ? List.of() : answer.results();
        List<IntegrationResult> found = results.stream().filter(r -> RegistryDtos.FOUND.equals(r.status())).toList();
        if (found.isEmpty()) {
            boolean allNotFound = !results.isEmpty()
                    && results.stream().allMatch(r -> RegistryDtos.NOT_FOUND.equals(r.status()));
            String mode = anyMock(results) ? "MOCK" : answer.mode();
            if (!allNotFound) {
                return RegistryLookupResult.unavailable(mode);
            }
            return new RegistryLookupResult(RegistryDtos.NOT_FOUND, mode, null, null, null, null, null, null, null,
                    null);
        }
        Set<IntegrationResult> used = new LinkedHashSet<>();
        String name = value(found, used, IntegrationRecord::legalName, null);
        String regon = value(found, used, IntegrationRecord::regon, null);
        String krs = value(found, used, IntegrationRecord::krs, null);
        String vat = value(found, used, IntegrationRecord::vatStatus, WHITE_LIST);
        String street = null;
        String postal = null;
        String city = null;
        for (IntegrationResult r : found) {
            IntegrationAddress a = r.record() == null ? null : r.record().address();
            if (a != null && (clean(a.street()) != null || clean(a.city()) != null)) {
                street = clean(a.street());
                postal = clean(a.postalCode());
                city = clean(a.city());
                used.add(r);
                break;
            }
        }
        boolean inactive = found.stream().anyMatch(r -> !WHITE_LIST.equals(r.registry()) && r.record() != null
                && Boolean.FALSE.equals(r.record().active()));
        // the white list's own 'active' only says "still on the VAT register": it stays visible through vatStatus
        boolean whiteListDown = results.stream()
                .anyMatch(r -> WHITE_LIST.equals(r.registry()) && RegistryDtos.UNAVAILABLE.equals(r.status()));
        String warning = inactive ? RegistryDtos.ENTITY_INACTIVE : whiteListDown ? RegistryDtos.REGISTRY_UNAVAILABLE : null;
        List<IntegrationResult> contributed = used.isEmpty() ? found : List.copyOf(used);
        String mode = anyMock(contributed) ? "MOCK"
                : contributed.stream().allMatch(r -> "LIVE".equals(r.mode())) ? "LIVE" : answer.mode();
        return new RegistryLookupResult(RegistryDtos.FOUND, mode, name, street, postal, city, regon, krs, vat, warning);
    }

    private static boolean anyMock(List<IntegrationResult> results) {
        return results.stream().anyMatch(r -> "MOCK".equals(r.mode()));
    }

    /** First non-blank value over the FOUND results; {@code onlyFrom} restricts it to one registry. */
    private static String value(List<IntegrationResult> found, Set<IntegrationResult> used,
                                Function<IntegrationRecord, String> field, String onlyFrom) {
        for (IntegrationResult r : found) {
            if (r.record() == null || onlyFrom != null && !onlyFrom.equals(r.registry())) {
                continue;
            }
            String v = clean(field.apply(r.record()));
            if (v != null) {
                used.add(r);
                return v;
            }
        }
        return null;
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
