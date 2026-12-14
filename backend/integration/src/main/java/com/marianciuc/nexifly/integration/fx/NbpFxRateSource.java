package com.marianciuc.nexifly.integration.fx;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * LIVE source: {@code GET {base}/api/exchangerates/rates/A/{code}/{date}/?format=json} of the NBP Web API. Key-less,
 * HTTPS only (plain HTTP is accepted for loopback hosts so a local stub can stand in during tests). Table A is published
 * on business days around 11:45-12:15; on other days NBP answers 404, which is "no rate that day" here. The host comes
 * only from configuration; code and date are validated before they reach the path (SSRF/path safety, as A10).
 */
public class NbpFxRateSource implements FxRateSource {

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private final String base;
    private final RestClient http;
    private final JsonMapper json;

    public NbpFxRateSource(String baseUrl, Duration timeout, JsonMapper json) {
        URI uri = URI.create(baseUrl.replaceAll("/+$", ""));
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean loopback = uri.getHost() != null && LOOPBACK.contains(uri.getHost().toLowerCase(java.util.Locale.ROOT));
        if (!https && !(loopback && "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("NBP base URL must be HTTPS: " + baseUrl);
        }
        this.base = uri.toString();
        this.json = json;
        HttpClient client = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public Optional<FxRate> fetch(String currency, LocalDate date) {
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("currency must be an ISO code");
        }
        URI uri = URI.create(base + "/api/exchangerates/rates/A/" + currency + "/" + date + "/?format=json");
        int status;
        String body;
        try {
            var reply = http.get().uri(uri).accept(MediaType.APPLICATION_JSON)
                    .exchange((req, res) -> new Object[] {res.getStatusCode().value(),
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)});
            status = (Integer) reply[0];
            body = (String) reply[1];
        } catch (RestClientException e) {
            throw new FxUnavailableException("NBP call failed: " + e.getMessage(), e);
        }
        if (status == 404) {
            return Optional.empty();
        }
        if (status < 200 || status >= 300) {
            throw new FxUnavailableException("NBP answered HTTP " + status);
        }
        try {
            JsonNode rate = json.readTree(body).path("rates").path(0);
            String mid = rate.path("mid").asString();
            String effective = rate.path("effectiveDate").asString();
            if (mid == null || mid.isBlank() || effective == null || effective.isBlank()) {
                throw new FxUnavailableException("NBP answered a body without a rate");
            }
            LocalDate effectiveDate = LocalDate.parse(effective);
            if (!effectiveDate.equals(date)) {
                throw new FxUnavailableException("NBP answered the rate of " + effectiveDate + " for " + date);
            }
            String code = json.readTree(body).path("code").asString(currency);
            return Optional.of(new FxRate(code, effectiveDate, new java.math.BigDecimal(mid),
                    rate.path("no").asString("")));
        } catch (FxUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new FxUnavailableException("NBP answered a malformed body", e);
        }
    }

    @Override
    public String mode() {
        return "LIVE";
    }
}
