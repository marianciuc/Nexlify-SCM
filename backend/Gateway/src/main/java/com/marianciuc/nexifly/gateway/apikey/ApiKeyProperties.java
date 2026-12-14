package com.marianciuc.nexifly.gateway.apikey;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * API-key login at the edge (WS-0b).
 *
 * @param signingKey base64 PKCS#8 DER of the EC (P-256) private key that signs the per-request JWT
 *                   ({@code NEXLIFY_GATEWAY_API_KEY_SIGNING_KEY}); blank = API keys are switched off (503)
 * @param tokenTtl   lifetime of that JWT; it only has to outlive one proxied call
 */
@ConfigurationProperties("nexlify.gateway.api-key")
public record ApiKeyProperties(String signingKey, @DefaultValue("60s") Duration tokenTtl) {

    public boolean configured() {
        return signingKey != null && !signingKey.isBlank();
    }
}
