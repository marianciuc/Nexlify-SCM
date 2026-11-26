package com.marianciuc.nexifly.integration.webhook;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * {@code X-Nexlify-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, t + "." + body)>} (spec 24 §6, OWASP
 * A08). During the 24 h after a rotation both secrets sign, giving two {@code v1} entries (receivers accept any).
 */
public final class WebhookSigner {

    public static final String HEADER = "X-Nexlify-Signature";

    private WebhookSigner() {
    }

    public static String hmacHex(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String header(long timestamp, String body, List<String> secrets) {
        StringBuilder sb = new StringBuilder("t=").append(timestamp);
        for (String secret : secrets) {
            sb.append(",v1=").append(hmacHex(secret, timestamp, body));
        }
        return sb.toString();
    }
}
