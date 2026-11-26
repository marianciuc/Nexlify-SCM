package com.marianciuc.nexifly.commons.http;

import java.net.http.HttpClient;
import java.util.function.Supplier;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Factory for service-to-service {@link RestClient}s: {@link InternalAuthInterceptor} (identity + signature +
 * correlation id) and the {@code nexlify.http.internal.*} timeouts. Starts from Boot's {@code RestClient.Builder}
 * when the service has one (message converters, observation), else {@link RestClient#builder()}.
 *
 * <pre>{@code
 * RestClient inventory = internalRestClients.forService("http://inventory:8080");
 * StockDto stock = inventory.get().uri("/api/v1/stock/{sku}", sku).retrieve().body(StockDto.class);
 * }</pre>
 */
public class InternalRestClients {

    private final Supplier<RestClient.Builder> builders;
    private final InternalAuthInterceptor interceptor;
    private final InternalHttpProperties properties;

    public InternalRestClients(Supplier<RestClient.Builder> builders, InternalAuthInterceptor interceptor,
                               InternalHttpProperties properties) {
        this.builders = builders;
        this.interceptor = interceptor;
        this.properties = properties;
    }

    /** Ready client for {@code baseUrl}. */
    public RestClient forService(String baseUrl) {
        return builder().baseUrl(baseUrl).build();
    }

    /** Fresh builder with the interceptor and timeouts already applied, for lanes that need more customization. */
    public RestClient.Builder builder() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(properties.readTimeout());
        return builders.get().requestFactory(factory).requestInterceptor(interceptor);
    }

    public InternalAuthInterceptor interceptor() {
        return interceptor;
    }
}
