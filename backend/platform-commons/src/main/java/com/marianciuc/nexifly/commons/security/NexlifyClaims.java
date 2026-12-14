package com.marianciuc.nexifly.commons.security;

/** Claim names of the Keycloak access token (design ADR-005, protocol mappers in {@code realm-export.json}). */
public final class NexlifyClaims {

    /** Nexlify user id (users DB id), from the Keycloak user attribute {@code nexlify_user_id}. */
    public static final String USER_ID = "user_id";
    /** Tenant (company) id, from the user attribute {@code company_id}. */
    public static final String COMPANY_ID = "company_id";
    /** Company capabilities (multivalued), from the user attribute {@code company_capabilities}. */
    public static final String CAPABILITIES = "capabilities";
    /** Keycloak realm roles: {@code realm_access.roles}. */
    public static final String REALM_ACCESS = "realm_access";
    public static final String ROLES = "roles";
    public static final String EMAIL = "email";

    /** Role of service-to-service callers (client credentials of {@code nexlify-internal}). */
    public static final String SYSTEM_ROLE = "SYSTEM_INTERNAL";
    /** {@code user_id} claim of the {@code nexlify-internal} service account. */
    public static final String SYSTEM_USER_ID = "00000000-0000-0000-0000-00000000000b";
    /** {@code company_id} claim of the {@code nexlify-internal} service account (Nexlify Platform). */
    public static final String SYSTEM_COMPANY_ID = "00000000-0000-0000-0000-000000000001";

    /** Role of an API-key caller (a company's connection key, WS-0b); the role canon of note 27 §6. */
    public static final String INTEGRATION_CLIENT_ROLE = "INTEGRATION_CLIENT";
    /** {@code iss} of the short-lived JWT the gateway signs for an API-key request (ADR-005 addendum, WS-0b). */
    public static final String API_KEY_ISSUER = "nexlify-gateway-api-key";
    /** Claim carrying the id of the connection whose key authenticated the call (also the {@code user_id}). */
    public static final String API_KEY_ID = "api_key_id";

    private NexlifyClaims() {
    }
}
