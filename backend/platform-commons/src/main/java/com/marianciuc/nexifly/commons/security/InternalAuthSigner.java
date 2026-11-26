package com.marianciuc.nexifly.commons.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Objects;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Produces the {@code X-Internal-Auth} value that binds the gateway identity headers to a shared secret:
 *
 * <pre>
 * v1.&lt;epochSeconds&gt;.&lt;base64url-no-padding(HMAC-SHA256(secret, userId|tenantId|roles|capabilities|epochSeconds))&gt;
 * </pre>
 *
 * The four values are the raw header values ({@code X-User-Id}, {@code X-Tenant-Id}, {@code X-User-Roles},
 * {@code X-Company-Capabilities}); {@code null} is signed as the empty string. The gateway signs with the same
 * algorithm; services use it to sign service-to-service calls that carry a user identity.
 */
public final class InternalAuthSigner {

    public static final String VERSION = "v1";
    private static final String ALGORITHM = "HmacSHA256";

    private InternalAuthSigner() {
    }

    public static String sign(String secret, String userId, String tenantId, String roles, String capabilities,
                              long epochSeconds) {
        return VERSION + "." + epochSeconds + "."
                + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac(secret, userId, tenantId, roles, capabilities, epochSeconds));
    }

    static byte[] mac(String secret, String userId, String tenantId, String roles, String capabilities,
                      long epochSeconds) {
        Objects.requireNonNull(secret, "secret");
        if (secret.isBlank()) {
            throw new IllegalArgumentException("secret must not be blank");
        }
        String message = nz(userId) + "|" + nz(tenantId) + "|" + nz(roles) + "|" + nz(capabilities) + "|" + epochSeconds;
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
