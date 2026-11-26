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

    private NexlifyClaims() {
    }
}
