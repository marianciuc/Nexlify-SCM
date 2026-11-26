package com.marianciuc.nexifly.commons.security;

/**
 * Identity headers set by the gateway after it validated the access token. The gateway strips these headers from
 * external requests and signs the ones it sets with {@link #INTERNAL_AUTH} (see {@link InternalAuthSigner}), so a
 * service only trusts them when the signature is valid and fresh (60 s). Configuration in every service:
 * {@code nexlify.security.internal-secret} (or env {@code NEXLIFY_INTERNAL_SECRET}), the same value as the
 * gateway's. Without a secret the service refuses to start unless {@code nexlify.security.allow-insecure-dev=true}
 * (auto-enabled for the {@code local}/{@code test} profiles and Spring Boot tests).
 */
public final class GatewayHeaders {

    public static final String USER_ID = "X-User-Id";
    /** Company (tenant) id. */
    public static final String TENANT_ID = "X-Tenant-Id";
    /** Comma-separated role names, without the {@code ROLE_} prefix. */
    public static final String USER_ROLES = "X-User-Roles";
    /** Comma-separated company capabilities (BUY, SELL, CARRY, PLATFORM). */
    public static final String COMPANY_CAPABILITIES = "X-Company-Capabilities";
    /**
     * HMAC signature over the four identity headers:
     * {@code v1.<epochSeconds>.<base64url-no-padding(HMAC-SHA256(secret, userId|tenantId|roles|capabilities|epochSeconds))>}.
     * Identity headers without a valid one are rejected with 401 {@code UNAUTHENTICATED}.
     */
    public static final String INTERNAL_AUTH = "X-Internal-Auth";

    private GatewayHeaders() {
    }
}
