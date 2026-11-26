package com.marianciuc.nexifly.gateway.security;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs the identity headers for downstream services. Format (verified by platform-commons
 * {@code GatewayHeadersAuthenticationFilter}):
 * {@code v1.<epochSeconds>.<base64url-nopad(HMAC-SHA256(secret, userId|tenantId|roles|capabilities|epochSeconds))>}
 * where each field is the exact forwarded header value (empty when absent). Services reject a skew &gt; 60 s.
 */
public final class InternalAuthSigner {

    private InternalAuthSigner() {
    }

    public static String sign(String secret, String userId, String tenantId, String roles, String capabilities,
                              long epochSeconds) {
        String message = nz(userId) + "|" + nz(tenantId) + "|" + nz(roles) + "|" + nz(capabilities) + "|" + epochSeconds;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return "v1." + epochSeconds + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
