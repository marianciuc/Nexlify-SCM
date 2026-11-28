package com.marianciuc.nexifly.integration.registry.adapter;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import com.marianciuc.nexifly.integration.registry.RegistryName;
import com.marianciuc.nexifly.integration.registry.RegistryUnavailableException;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * LIVE mode (off by default): REST GETs to the public white list, KRS and VIES; REGON goes to the GUS BIR1 SOAP
 * client ({@link Bir1RegonTransport}) when a user key is configured. The host comes only from the configured
 * allow-list {@code nexlify.integration.registries.live-urls} (A10/SSRF); the path is built by the adapters from
 * digits-only identifiers. Registries without a configured URL (CEIDG needs a token) are UNAVAILABLE in LIVE mode.
 */
public class LiveRegistryTransport implements RegistryTransport, AutoCloseable {

    private final Map<String, String> baseUrls;
    private final RestClient http;
    private final Bir1RegonTransport regon;

    public LiveRegistryTransport(Map<String, String> baseUrls, Duration timeout) {
        this(baseUrls, timeout, null);
    }

    public LiveRegistryTransport(Map<String, String> baseUrls, Duration timeout, Bir1RegonTransport regon) {
        this.regon = regon;
        this.baseUrls = Map.copyOf(baseUrls);
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public Reply get(RegistryName registry, String pathAndQuery) {
        if (registry == RegistryName.REGON) {
            if (regon == null) {
                throw new RegistryUnavailableException("LIVE adapter for REGON is not configured (no BIR1 key)");
            }
            return regon.get(registry, pathAndQuery);
        }
        String base = baseUrls.get(registry.name());
        if (base == null || base.isBlank()) {
            throw new RegistryUnavailableException("LIVE adapter for " + registry + " is not configured");
        }
        if (!pathAndQuery.startsWith("/") || pathAndQuery.contains("//") || pathAndQuery.contains("@")) {
            throw new IllegalArgumentException("Registry path must be relative: " + pathAndQuery);
        }
        URI uri = URI.create(base.replaceAll("/+$", "") + pathAndQuery);
        try {
            return http.get().uri(uri).accept(MediaType.APPLICATION_JSON)
                    .exchange((req, res) -> new Reply(res.getStatusCode().value(),
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (RestClientException e) {
            throw new RegistryUnavailableException(registry + " LIVE call failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        if (regon != null) {
            regon.close();
        }
    }
}
