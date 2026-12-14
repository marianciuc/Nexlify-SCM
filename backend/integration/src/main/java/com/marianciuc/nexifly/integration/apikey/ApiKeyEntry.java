package com.marianciuc.nexifly.integration.apikey;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * What the gateway needs to authenticate a request by API key (value of {@code apikey:v1:<sha256>} in Redis, WS-0b).
 * Never contains the secret or its hash. {@code featureApi} is the plan flag: false keeps the key known but makes the
 * gateway answer 402 {@code FEATURE_NOT_IN_PLAN}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ApiKeyEntry(String connectionId, String companyId, String name, List<String> scopes,
                          List<String> capabilities, int rateLimitPerMinute, boolean featureApi) {

    public ApiKeyEntry {
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
    }
}
