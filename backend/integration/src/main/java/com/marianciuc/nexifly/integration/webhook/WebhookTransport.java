package com.marianciuc.nexifly.integration.webhook;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** HTTP POST of a signed webhook body; replaced in tests. Must never follow redirects (SSRF). */
public interface WebhookTransport {

    /** @param code HTTP status, 0 when no response (timeout, refused) */
    record Response(int code, long durationMs, String body, String error) {
        public boolean ok() {
            return code >= 200 && code < 300;
        }
    }

    Response post(URI url, Map<String, String> headers, String body, Duration timeout);
}
