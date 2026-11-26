package com.marianciuc.nexifly.commons.http;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code nexlify.http.internal.*} for {@link InternalRestClients}.
 *
 * @param connectTimeout TCP connect timeout (default 2 s)
 * @param readTimeout    response timeout (default 5 s)
 */
@ConfigurationProperties("nexlify.http.internal")
public record InternalHttpProperties(Duration connectTimeout, Duration readTimeout) {

    public InternalHttpProperties {
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
    }
}
