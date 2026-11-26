package com.marianciuc.nexifly.integration.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class WebhookSignerTest {

    private static final String BODY = "{\"id\":\"evt_1\"}";

    @Test
    void hmacMatchesKnownVector() {
        // python3: hmac.new(b'whsec_test', b'1700000000.{"id":"evt_1"}', sha256).hexdigest()
        assertThat(WebhookSigner.hmacHex("whsec_test", 1_700_000_000L, BODY))
                .isEqualTo("c89214b5b5da833daed6f0b8c5bb6bd58cea9022bd80ccc78230f3942d632925");
    }

    @Test
    void headerCarriesTimestampAndOneSignaturePerSecret() {
        String header = WebhookSigner.header(1_700_000_000L, BODY, List.of("whsec_test", "whsec_old"));
        assertThat(header).startsWith("t=1700000000,v1=c89214b5b5da833daed6f0b8c5bb6bd58cea9022bd80ccc78230f3942d632925,v1=");
        assertThat(header.split(",v1=")).hasSize(3);
    }

    @Test
    void anyChangeOfBodyOrTimestampChangesTheSignature() {
        String base = WebhookSigner.hmacHex("s", 1L, BODY);
        assertThat(WebhookSigner.hmacHex("s", 2L, BODY)).isNotEqualTo(base);
        assertThat(WebhookSigner.hmacHex("s", 1L, BODY + " ")).isNotEqualTo(base);
        assertThat(WebhookSigner.hmacHex("t", 1L, BODY)).isNotEqualTo(base);
    }
}
