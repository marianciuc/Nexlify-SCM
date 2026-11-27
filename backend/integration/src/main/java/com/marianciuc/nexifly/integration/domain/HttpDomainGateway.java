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
        // PRICE shares the offer upsert (by external SKU) and LOCATION the plain POST: one call site per verb
        return switch (route(kind, normalized)) {
            case "OFFERS", "PRICE" -> offerOutcome(kind, call(HttpMethod.PUT, props.inventoryUrl()
                    + "/api/v1/catalog/offers/by-external/" + UriUtils.encodePathSegment(externalId,
                    StandardCharsets.UTF_8) + (PRICE.equals(kind) ? "/price" : ""),
                    PRICE.equals(kind) ? priceBody(normalized) : offerBody(normalized),
                    acting, idempotencyKey));
            case "RECEIPTS" -> call(HttpMethod.POST, props.inventoryUrl() + "/api/v1/inventory/documents",
                    receiptBody(externalId, normalized), acting, idempotencyKey);
            case "ORDERS", "LOCATION", PRICE_AGREEMENT -> postOutcome(route(kind, normalized), normalized,
                    call(HttpMethod.POST, postUrl(route(kind, normalized), acting),
                            postBody(route(kind, normalized), externalId, normalized), acting, idempotencyKey));
            default -> new DomainResult(DomainResult.Status.REJECTED, 422, false, null, "IMPORT_KIND_UNSUPPORTED",
                    "Nieobsługiwany rodzaj importu " + kind);
        };
    }

    static final String PRICE = "PRICE";
    static final String LOCATION = "LOCATION";
    /** PRICE row with a resolved buyer: contract price → orders {@code POST /orders/price-agreements}. */
    static final String PRICE_AGREEMENT = "PRICE_AGREEMENT";

    static String route(String kind, Map<String, String> normalized) {
        return PRICE.equals(kind) && normalized.get(KNOWN_BUYER_ID) != null ? PRICE_AGREEMENT : kind;
    }

    /**
     * ORDERS → orders {@code POST /orders/imports}; LOCATION → users {@code POST /companies/{acting}/locations}
     * (note 24 §5.3), an upsert keyed by {@code id} in the body once ExternalRef knows the location.
     */
    String postUrl(String kind, ActingCompany acting) {
        return switch (kind) {
            case LOCATION -> props.usersUrl() + "/api/v1/companies/" + acting.companyId() + "/locations";
            case PRICE_AGREEMENT -> props.ordersUrl() + "/api/v1/orders/price-agreements";
            default -> props.ordersUrl() + "/api/v1/orders/imports";
        };
    }

    static Object postBody(String kind, String externalId, Map<String, String> normalized) {
        return switch (kind) {
            case LOCATION -> locationBody(normalized);
            case PRICE_AGREEMENT -> agreementBody(externalId, normalized);
            default -> Map.of("externalId", externalId, "source", "IMPORT", "fields", normalized);
        };
    }

    /** Contract price → orders {buyerCompanyId, offerId, agreedPriceNet, minQty, validFrom?, validTo?, externalRef}. */
    static Map<String, Object> agreementBody(String externalId, Map<String, String> n) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("buyerCompanyId", n.get(KNOWN_BUYER_ID));
        body.put("offerId", n.get(KNOWN_OFFER_ID));
        body.put("agreedPriceNet", n.get("netPrice"));
        body.put("minQty", n.get("minQty") == null ? 1 : Integer.parseInt(n.get("minQty")));
        if (n.get("validFrom") != null) {
            body.put("validFrom", n.get("validFrom"));
        }
        if (n.get("validTo") != null) {
            body.put("validTo", n.get("validTo"));
        }
        body.put("externalRef", externalId);
        return body;
    }

    static DomainResult offerOutcome(String kind, DomainResult r) {
        return PRICE.equals(kind) ? priceOutcome(r) : r;
    }

    static DomainResult postOutcome(String kind, Map<String, String> normalized, DomainResult r) {
        if (LOCATION.equals(kind)) {
            return locationOutcome(r, normalized.get(KNOWN_INTERNAL_ID));
        }
        if (PRICE_AGREEMENT.equals(kind) && r.status() == DomainResult.Status.REJECTED
                && "CATALOG_OFFER_UNKNOWN".equals(r.code())) {
            return new DomainResult(r.status(), r.httpStatus(), false, null, "PRICE_OFFER_UNKNOWN", null);
        }
        return r;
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

    /** PRICE row → inventory {@code PUT /catalog/offers/by-external/{sku}/price} body {price, currency, moq}. */
    static Map<String, Object> priceBody(Map<String, String> n) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("price", n.get("netPrice"));
        body.put("currency", "PLN");
        body.put("moq", n.get("moq") == null ? null : Integer.valueOf(n.get("moq")));
        return body;
    }

    private static final java.util.regex.Pattern MIN_PRICE =
            java.util.regex.Pattern.compile("\"minPrice\"\\s*:\\s*\"?([0-9.]+)");

    /**
     * 404 OFFER_UNKNOWN → PRICE_OFFER_UNKNOWN; 422 MARGIN_BELOW_MIN keeps its code with a readable detail (the
     * minimum price from inventory's violation list); a price change never counts as "created".
     */
    static DomainResult priceOutcome(DomainResult r) {
        if (r.status() == DomainResult.Status.APPLIED) {
            return new DomainResult(r.status(), r.httpStatus(), false, r.internalId(), r.code(), r.detail());
        }
        if (r.status() == DomainResult.Status.REJECTED && "OFFER_UNKNOWN".equals(r.code())) {
            return new DomainResult(r.status(), r.httpStatus(), false, null, "PRICE_OFFER_UNKNOWN", null);
        }
        if (r.status() == DomainResult.Status.REJECTED && "MARGIN_BELOW_MIN".equals(r.code())) {
            java.util.regex.Matcher m = MIN_PRICE.matcher(r.detail() == null ? "" : r.detail());
            return new DomainResult(r.status(), r.httpStatus(), false, null, r.code(), m.find() ? m.group(1) : null);
        }
        return r;
    }

    /**
     * LOCATION row → users {@code SaveAddress}: {@code id} = the location already linked to this address code
     * (update) or null (create), plus the ERP address code for traceability.
     */
    static Map<String, Object> locationBody(Map<String, String> n) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", n.get(KNOWN_INTERNAL_ID));
        body.put("name", n.get("name"));
        body.put("street", n.get("street"));
        body.put("postalCode", n.get("postalCode"));
        body.put("city", n.get("city"));
        body.put("contact", n.get("contact"));
        body.put("window", n.get("window"));
        body.put("liftRequired", Boolean.parseBoolean(n.get("liftRequired")));
        Map<String, Object> geo = new LinkedHashMap<>();
        geo.put("lat", Double.valueOf(n.get("lat")));
        geo.put("lng", Double.valueOf(n.get("lng")));
        body.put("geo", geo);
        body.put("externalCode", n.get("externalCode"));
        body.put("source", "IMPORT");
        return body;
    }

    /** An upsert without a known location id created one (users answers 200/201 with the address). */
    static DomainResult locationOutcome(DomainResult r, String knownId) {
        if (r.status() != DomainResult.Status.APPLIED) {
            return r;
        }
        return new DomainResult(r.status(), r.httpStatus(), knownId == null,
                r.internalId() != null ? r.internalId() : knownId, r.code(), r.detail());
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
        String url = exportKind.contains(":") ? lookupUrl(exportKind) : switch (exportKind) {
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
        JsonNode array = node == null ? null : node.isArray() ? node
                : node.isObject() && exportKind.contains(":") ? json.createArrayNode().add(node) : node.path("content");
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

    /** Lookup queries of the import pipeline ({@code PREFIX:args}); a single-object answer becomes one row. */
    String lookupUrl(String query) {
        String prefix = query.substring(0, query.indexOf(':'));
        String arg = query.substring(query.indexOf(':') + 1);
        return switch (prefix) {
            case OFFERS_BY_GTIN -> offersByGtinUrl(query);
            case COMPANY_BY_NIP -> {
                if (!arg.matches("\\d{10}")) {
                    throw new IllegalArgumentException(query);
                }
                yield props.usersUrl() + "/api/v1/companies/by-nip/" + arg;
            }
            case OFFER_BY_EXTERNAL -> props.inventoryUrl() + "/api/v1/catalog/offers/by-external/"
                    + java.net.URLEncoder.encode(arg, StandardCharsets.UTF_8).replace("+", "%20");
            default -> throw new IllegalArgumentException(query);
        };
    }

    /** {@code OFFERS_BY_GTIN:<gtin>[:<sellerId>]} → inventory {@code GET /catalog/offers/by-gtin/{gtin}?sellerId=}. */
    String offersByGtinUrl(String query) {
        String[] parts = query.split(":", -1);
        if (parts.length < 2 || !parts[1].matches("\\d{8,14}")
                || parts.length > 2 && !parts[2].matches("[0-9a-fA-F-]{36}")) {
            throw new IllegalArgumentException(query);
        }
        return props.inventoryUrl() + "/api/v1/catalog/offers/by-gtin/" + parts[1]
                + (parts.length > 2 ? "?sellerId=" + parts[2] : "");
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
