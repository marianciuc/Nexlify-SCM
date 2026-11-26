package com.marianciuc.nexifly.integration.domain;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.ResourceAccessException;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@link DomainGateway} over RestClient. Imports carry the SYSTEM_INTERNAL identity and the acting company; exports the caller's JWT. */
@Component
public class HttpDomainGateway implements DomainGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpDomainGateway.class);

    /** Imports: always SYSTEM_INTERNAL, the only identity for which domains honour {@code X-Acting-Company-Id}. */
    private final RestClient systemClient;
    /** Exports: run inside the user's request, so the caller's JWT is propagated (own-tenant reads). */
    private final RestClient userClient;
    private final IntegrationProperties props;
    private final JsonMapper json;

    public HttpDomainGateway(IntegrationProperties props, JsonMapper json, InternalRestClients internalRestClients) {
        this.props = props;
        this.json = json;
        // commons clients (ADR-005): bearer JWT + correlation id; JDK HttpClient never follows redirects by default
        this.systemClient = internalRestClients.systemBuilder().build();
        this.userClient = internalRestClients.builder().build();
    }

    @Override
    public DomainResult apply(String kind, ActingCompany acting, String externalId, Map<String, String> normalized,
                              String idempotencyKey) {
        return switch (kind) {
            case "OFFERS" -> call(HttpMethod.PUT, props.inventoryUrl() + "/api/v1/catalog/offers/by-external/"
                    + UriUtils.encodePathSegment(externalId, StandardCharsets.UTF_8), offerBody(normalized), acting,
                    idempotencyKey);
            case "RECEIPTS" -> call(HttpMethod.POST, props.inventoryUrl() + "/api/v1/inventory/documents",
                    receiptBody(externalId, normalized), acting, idempotencyKey);
            case "ORDERS" -> call(HttpMethod.POST, props.ordersUrl() + "/api/v1/orders/imports",
                    Map.of("externalId", externalId, "source", "IMPORT", "fields", normalized), acting, idempotencyKey);
            default -> new DomainResult(DomainResult.Status.REJECTED, 422, false, null, "IMPORT_KIND_UNSUPPORTED",
                    "Nieobsługiwany rodzaj importu " + kind);
        };
    }

    /**
     * Category for offers whose GTIN is not in the master catalog yet (inventory creates a product proposal and
     * answers 422 CATALOG_CATEGORY_UNKNOWN without one). A {@code kategoria} column wins; otherwise this default,
     * which catalog moderation can re-classify while reviewing the proposal.
     */
    static final String DEFAULT_OFFER_CATEGORY = "packaging";

    static Map<String, Object> offerBody(Map<String, String> n) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("externalSku", n.get("externalSku"));
        body.put("name", n.get("offerName"));
        body.put("gtin", n.get("gtin"));
        body.put("netPrice", n.get("netPrice"));
        body.put("moq", n.get("moq") == null ? null : Integer.valueOf(n.get("moq")));
        body.put("warehouseCode", n.get("warehouseCode"));
        String category = n.get("category");
        body.put("category", category == null || category.isBlank() ? DEFAULT_OFFER_CATEGORY : category);
        body.put("source", "IMPORT");
        return body;
    }

    static Map<String, Object> receiptBody(String externalId, Map<String, String> n) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "PZ");
        body.put("externalRef", externalId);
        body.put("source", "IMPORT");
        body.put("fields", n);
        return body;
    }

    private DomainResult call(HttpMethod method, String url, Object body, ActingCompany acting, String idemKey) {
        try {
            return systemClient.method(method)
                    .uri(URI.create(url))
                    .headers(h -> identity(h, acting, idemKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .exchange((req, res) -> {
                        int status = res.getStatusCode().value();
                        String text = StreamUtils.copyToString(res.getBody(), StandardCharsets.UTF_8);
                        JsonNode node = parse(text);
                        if (status >= 200 && status < 300) {
                            String outcome = node == null ? "" : node.path("outcome").asString("");
                            boolean created = status == 201 || "PROPOSED".equals(outcome) || "LINKED".equals(outcome)
                                    || "CREATED".equals(outcome);
                            String id = node == null ? null : firstText(node, "id", "offerId", "documentId", "orderId");
                            return DomainResult.applied(status, created, id);
                        }
                        String code = node == null ? null : firstText(node, "code", "errorCode", "title");
                        String detail = node == null ? text : firstText(node, "detail", "message");
                        if (status == 409 && (code == null || code.contains("IDEMPOTEN") || code.contains("DUPLICATE"))) {
                            return new DomainResult(DomainResult.Status.DUPLICATE, status, false, null, code, detail);
                        }
                        if (status >= 500 || status == 429 || status == 404 && code == null) {
                            return DomainResult.unavailable(status, "HTTP " + status + " z " + req.getURI().getHost());
                        }
                        return new DomainResult(DomainResult.Status.REJECTED, status, false, null,
                                code == null ? "HTTP_" + status : code, detail);
                    });
        } catch (ResourceAccessException e) {
            log.warn("Domain call {} {} failed: {}", method, url, e.getMessage());
            return DomainResult.unavailable(0, "Brak połączenia z " + URI.create(url).getHost() + ":" + URI.create(url).getPort()
                    + " (" + e.getMostSpecificCause().getClass().getSimpleName() + ")");
        }
    }

    @Override
    public List<Map<String, Object>> fetch(String exportKind, ActingCompany acting) {
        String url = switch (exportKind) {
            case "ORDERS" -> props.ordersUrl() + "/api/v1/orders";
            case "INVOICES" -> props.billingUrl() + "/api/v1/billing/invoices";
            case "STOCK" -> props.inventoryUrl() + "/api/v1/inventory/stock-levels";
            default -> throw new IllegalArgumentException(exportKind);
        };
        String text = userClient.get().uri(URI.create(url))
                .headers(h -> identity(h, acting, null))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(String.class);
        JsonNode node = parse(text);
        JsonNode array = node == null ? null : node.isArray() ? node : node.path("content");
        List<Map<String, Object>> rows = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                Map<String, Object> flat = new LinkedHashMap<>();
                flatten("", item, flat);
                rows.add(flat);
            }
        }
        return rows;
    }

    /** Scalar fields and one level of nested objects ({@code total.amount}); arrays are skipped. */
    static void flatten(String prefix, JsonNode node, Map<String, Object> out) {
        for (Map.Entry<String, JsonNode> e : node.properties()) {
            String key = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            JsonNode v = e.getValue();
            if (v.isObject() && prefix.isEmpty()) {
                flatten(key, v, out);
            } else if (v.isValueNode() || v.isNull()) {
                out.put(key, v.isNull() ? "" : v.asString());
            }
        }
    }

    /**
     * Bearer token and correlation id are set by the commons {@code InternalAuthInterceptor}; this adds only the
     * company the import acts for (note 03 §5: honoured only for SYSTEM_INTERNAL principals) and the idempotency key.
     */
    private void identity(HttpHeaders h, ActingCompany acting, String idemKey) {
        h.set("X-Acting-Company-Id", acting.companyId().toString());
        if (idemKey != null) {
            h.set("Idempotency-Key", idemKey);
        }
    }

    private JsonNode parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return json.readTree(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstText(JsonNode node, String... names) {
        for (String n : names) {
            JsonNode v = node.get(n);
            if (v != null && !v.isNull() && !v.asString("").isBlank()) {
                return v.asString();
            }
        }
        return null;
    }
}
