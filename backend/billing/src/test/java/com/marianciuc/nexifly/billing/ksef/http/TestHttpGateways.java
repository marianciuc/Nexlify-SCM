package com.marianciuc.nexifly.billing.ksef.http;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

/** The HTTP gateway with a short request timeout, for integration tests against {@code KsefStubServer}. */
public final class TestHttpGateways {

    private TestHttpGateways() {
    }

    public static HttpKsefGateway withTimeout(URI baseUrl, Duration requestTimeout, Clock clock) {
        return new HttpKsefGateway(baseUrl, HttpKsefGateway.defaultClient(), requestTimeout, Duration.ofMillis(10), 5,
                clock);
    }
}
