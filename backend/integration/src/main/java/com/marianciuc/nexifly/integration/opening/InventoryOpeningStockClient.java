package com.marianciuc.nexifly.integration.opening;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * inventory {@code POST /api/v1/inventory/opening-stock}. The call runs inside the user's request with the caller's
 * own JWT (the propagating client of commons), never the system identity: tenant, roles and plan limits of inventory
 * apply to the user. Lives next to its only user instead of in {@code domain}, which stays framework-free.
 */
@Component
public class InventoryOpeningStockClient {

    private static final Logger log = LoggerFactory.getLogger(InventoryOpeningStockClient.class);

    /** HTTP status (0 = inventory could not be reached) and body text. */
    public record Response(int status, String body) {
    }

    private final RestClient userClient;
    private final IntegrationProperties props;

    /**
     * The commons propagating client with its own read timeout: an apply posts documents for a whole file and
     * legitimately takes longer than the 5 s of the other domain calls.
     */
    @Autowired
    public InventoryOpeningStockClient(IntegrationProperties props, InternalRestClients internalRestClients,
                                       @Value("${nexlify.integration.opening-stock-timeout:120s}") Duration timeout) {
        this.props = props;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(timeout);
        this.userClient = internalRestClients.builder().requestFactory(factory).build();
    }

    /** For tests: any client. */
    InventoryOpeningStockClient(IntegrationProperties props, RestClient client) {
        this.props = props;
        this.userClient = client;
    }

    /** {@code idempotencyKey} is sent as {@code X-Opening-Stock-Key} of an apply (a dry run needs none). Deliberately not
     * {@code Idempotency-Key}: the platform filter would store a failed (4xx) answer of this user and replay it for
     * the same key and file after the cause is fixed; inventory keeps its own run row and request hash. */
    public Response send(boolean dryRun, String jsonBody, String idempotencyKey) {
        String url = props.inventoryUrl() + "/api/v1/inventory/opening-stock?dryRun=" + dryRun;
        try {
            return userClient.post().uri(URI.create(url))
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .headers(h -> {
                        if (!dryRun && idempotencyKey != null) {
                            h.set("X-Opening-Stock-Key", idempotencyKey);
                        }
                    })
                    .body(jsonBody)
                    .exchange((req, res) -> new Response(res.getStatusCode().value(),
                            StreamUtils.copyToString(res.getBody(), StandardCharsets.UTF_8)));
        } catch (ResourceAccessException e) {
            log.warn("Opening stock call {} failed: {}", url, e.getMessage());
            return new Response(0, "");
        }
    }
}
