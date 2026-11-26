package com.marianciuc.nexifly.orders.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Outbound HTTP goes through platform-commons {@code InternalRestClients} (caller's bearer JWT inside a request,
 * {@code nexlify-internal} client-credentials token outside one; timeouts {@code nexlify.http.internal.*}); this class only registers the orders properties.
 */
@Configuration
@EnableConfigurationProperties(OrdersProperties.class)
public class HttpClientsConfig {
}
