package com.marianciuc.nexifly.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Gateway → service trust. {@code nexlify.security.internal-secret} (env {@code NEXLIFY_INTERNAL_SECRET}) is the HMAC
 * key for {@code X-Internal-Auth}; services verify it with the same secret (platform-commons). Fail closed: the
 * gateway refuses to start without it (profile {@code local} supplies a dev value).
 */
@ConfigurationProperties("nexlify.security")
public record GatewaySecurityProperties(String internalSecret) {

    public GatewaySecurityProperties {
        if (internalSecret == null || internalSecret.isBlank()) {
            throw new IllegalStateException("nexlify.security.internal-secret (env NEXLIFY_INTERNAL_SECRET) must be set: "
                    + "the gateway signs the identity headers with it");
        }
    }
}
