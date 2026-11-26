package com.marianciuc.nexifly.gateway.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.UUID;

/**
 * Value of {@code opaque:access:<opq_acc_…>} in Redis, written by the users service
 * ({@code users/.../auth/SessionData.java}). Only the identity fields are read here.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionData(
        UUID userId,
        String email,
        UUID companyId,
        List<String> roles,
        List<String> companyCapabilities
) {
    public SessionData {
        roles = roles == null ? List.of() : roles;
        companyCapabilities = companyCapabilities == null ? List.of() : companyCapabilities;
    }
}
