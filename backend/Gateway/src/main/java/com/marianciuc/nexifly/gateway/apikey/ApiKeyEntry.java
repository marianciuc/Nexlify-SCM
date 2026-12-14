package com.marianciuc.nexifly.gateway.apikey;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Value of {@code apikey:v1:<sha256 of the key>} in Redis, written by integration (same JSON field names as
 * {@code integration/.../apikey/ApiKeyEntry}). Holds no secret.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ApiKeyEntry(String connectionId, String companyId, String name, List<String> scopes,
                          List<String> capabilities, int rateLimitPerMinute, boolean featureApi) {

    public ApiKeyEntry {
        scopes = scopes == null ? List.of() : scopes;
        capabilities = capabilities == null ? List.of() : capabilities;
    }
}
