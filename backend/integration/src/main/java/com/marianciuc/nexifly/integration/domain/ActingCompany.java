package com.marianciuc.nexifly.integration.domain;

import java.util.List;
import java.util.UUID;

/** Company on whose behalf integration calls a domain (spec 24 §8, header {@code X-Acting-Company-Id}). */
public record ActingCompany(UUID companyId, UUID userId, List<String> roles, List<String> capabilities) {

    public ActingCompany {
        roles = roles == null ? List.of() : List.copyOf(roles);
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
    }
}
