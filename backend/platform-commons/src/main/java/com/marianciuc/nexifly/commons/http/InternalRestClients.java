package com.marianciuc.nexifly.commons.http;

import java.net.http.HttpClient;
import java.util.function.Supplier;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Factory for service-to-service {@link RestClient}s: bearer token + correlation id ({@link InternalAuthInterceptor})
 * and the {@code nexlify.http.internal.*} timeouts. Starts from Boot's {@code RestClient.Builder} when the service
 * has one (message converters, observation), else {@link RestClient#builder()}.
 *
 * <pre>{@code
 * RestClient inventory = internalRestClients.forService("http://inventory:8083");     // caller's JWT / system
 * RestClient orders = internalRestClients.forServiceAsSystem("http://orders:8082");   // always SYSTEM_INTERNAL
 * }</pre>
 */
public class InternalRestClients {

    private final Supplier<RestClient.Builder> builders;
    private final InternalAuthInterceptor propagating;
    private final InternalAuthInterceptor system;
    private final InternalHttpProperties properties;

    public InternalRestClients(Supplier<RestClient.Builder> builders, InternalTokenProvider tokens,
                               InternalHttpProperties properties) {
        this.builders = builders;
        this.propagating = new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE);
        this.system = new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.SYSTEM);
        this.properties = properties;
    }

    /** Client for {@code baseUrl} that propagates the caller's JWT (system token outside a request). */
    public RestClient forService(String baseUrl) {
        return builder().baseUrl(baseUrl).build();
    }

    /** Client for {@code baseUrl} that always authenticates as the system identity ({@code SYSTEM_INTERNAL}). */
    public RestClient forServiceAsSystem(String baseUrl) {
        return systemBuilder().baseUrl(baseUrl).build();
    }

    /** Fresh builder (propagating mode) with timeouts applied, for lanes that need more customization. */
    public RestClient.Builder builder() {
        return base().requestInterceptor(propagating);
    }

    /** Fresh builder that always uses the system identity. */
    public RestClient.Builder systemBuilder() {
        return base().requestInterceptor(system);
    }

    public InternalAuthInterceptor interceptor() {
        return propagating;
    }

    private RestClient.Builder base() {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(properties.readTimeout());
        return builders.get().requestFactory(factory);
    }
}
