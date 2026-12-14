package com.marianciuc.nexifly.logistic.courier.inpost;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.logistic.courier.CarrierException;
import com.marianciuc.nexifly.logistic.courier.CarrierException.Kind;
import com.marianciuc.nexifly.logistic.courier.CarrierPort;
import com.marianciuc.nexifly.logistic.courier.CourierProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * InPost ShipX adapter (WS-7 spec §5.2), API shape verified against the ShipX documentation on 2026-12-14:
 * {@code POST /v1/organizations/{id}/shipments} (asynchronous: status {@code created}, no tracking number),
 * {@code GET /v1/shipments/{id}} (poll until {@code confirmed}/tracking number), {@code GET /v1/shipments/{id}/label?format=},
 * {@code DELETE /v1/shipments/{id}} (only {@code created}/{@code offers_prepared}). Bearer token. The sandbox can be slow
 * (&gt; 2 s) and may answer 2xx with an empty body: an empty body is an error and a GET is repeated once.
 */
public class InPostShipXCarrier implements CarrierPort {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final int MAX_ERROR_TEXT = 300;

    private final HttpClient http;
    private final String baseUrl;
    private final String organizationId;
    private final String token;
    private final java.time.Duration requestTimeout;

    public InPostShipXCarrier(CourierProperties.InPost props) {
        this(HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build(), props);
    }

    InPostShipXCarrier(HttpClient http, CourierProperties.InPost props) {
        this.http = http;
        this.baseUrl = props.baseUrl().replaceAll("/+$", "");
        this.organizationId = props.organizationId().trim();
        this.token = props.token().trim();
        this.requestTimeout = props.requestTimeout();
        if (!this.organizationId.matches("[0-9]{1,18}")) {
            throw new IllegalArgumentException("INPOST_SHIPX_ORGANIZATION_ID must be numeric");
        }
    }

    @Override
    public String code() {
        return "INPOST";
    }

    @Override
    public ProviderParcel createShipment(ParcelRequest r) {
        String body = MAPPER.writeValueAsString(payload(r));
        HttpResponse<byte[]> res = send(HttpRequest.newBuilder(uri("/v1/organizations/" + organizationId + "/shipments"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)), false);
        return parcel(json(res));
    }

    @Override
    public ProviderParcel getStatus(String providerShipmentId) {
        return parcel(json(send(HttpRequest.newBuilder(uri("/v1/shipments/" + id(providerShipmentId))).GET(), true)));
    }

    @Override
    public byte[] getLabel(String providerShipmentId, LabelFormat format) {
        HttpResponse<byte[]> res;
        try {
            res = send(HttpRequest.newBuilder(uri("/v1/shipments/" + id(providerShipmentId) + "/label?format="
                    + URLEncoder.encode(format.extension(), StandardCharsets.UTF_8))).GET(), true);
        } catch (CarrierException e) {
            // a shipment that is not confirmed yet has no label; ShipX answers 4xx
            if (e.kind() == Kind.REJECTED) {
                throw new CarrierException(Kind.NOT_READY, e.getMessage(), e);
            }
            throw e;
        }
        return res.body();
    }

    @Override
    public void cancel(String providerShipmentId) {
        send(HttpRequest.newBuilder(uri("/v1/shipments/" + id(providerShipmentId))).DELETE(), false, true);
    }

    /** Request body of simplified mode: receiver, parcels, service, target point or address (ShipX docs, creating a shipment). */
    static Map<String, Object> payload(ParcelRequest r) {
        Map<String, Object> receiver = new LinkedHashMap<>();
        if (r.receiver().companyName() != null && !r.receiver().companyName().isBlank()) {
            receiver.put("company_name", r.receiver().companyName());
        }
        receiver.put("first_name", r.receiver().firstName());
        receiver.put("last_name", r.receiver().lastName());
        receiver.put("email", r.receiver().email());
        receiver.put("phone", r.receiver().phone());
        Map<String, Object> body = new LinkedHashMap<>();
        if (r.service() == ServiceType.LOCKER) {
            body.put("service", "inpost_locker_standard");
            body.put("receiver", receiver);
            body.put("parcels", Map.of("template", template(r.size())));
            Map<String, Object> custom = new LinkedHashMap<>();
            custom.put("target_point", r.lockerCode());
            custom.put("sending_method", "dispatch_order");
            body.put("custom_attributes", custom);
        } else {
            body.put("service", "inpost_courier_standard");
            Map<String, Object> address = new LinkedHashMap<>();
            address.put("street", r.address().street());
            address.put("building_number", r.address().buildingNumber());
            address.put("city", r.address().city());
            address.put("post_code", r.address().postCode());
            address.put("country_code", "PL");
            receiver.put("address", address);
            body.put("receiver", receiver);
            body.put("parcels", List.of(parcel(r)));
        }
        if (r.reference() != null && !r.reference().isBlank()) {
            body.put("reference", r.reference());
        }
        if (r.comments() != null && !r.comments().isBlank()) {
            body.put("comments", r.comments());
        }
        return body;
    }

    /** Locker sizes A/B/C are ShipX's small/medium/large templates. */
    static String template(String size) {
        return switch (size) {
            case "A" -> "small";
            case "B" -> "medium";
            case "C" -> "large";
            default -> throw new IllegalArgumentException("Unknown parcel size " + size);
        };
    }

    /** Courier parcels carry real dimensions (millimetres): the locker slot sizes A 8x38x64, B 19x38x64, C 41x38x64 cm. */
    private static Map<String, Object> parcel(ParcelRequest r) {
        int height = switch (r.size()) {
            case "A" -> 80;
            case "B" -> 190;
            default -> 410;
        };
        Map<String, Object> dimensions = new LinkedHashMap<>();
        dimensions.put("length", "640");
        dimensions.put("width", "380");
        dimensions.put("height", String.valueOf(height));
        dimensions.put("unit", "mm");
        Map<String, Object> weight = new LinkedHashMap<>();
        weight.put("amount", String.valueOf(r.weightGrams() / 1000.0));
        weight.put("unit", "kg");
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("dimensions", dimensions);
        p.put("weight", weight);
        p.put("is_non_standard", false);
        return p;
    }

    private static ProviderParcel parcel(JsonNode n) {
        JsonNode id = n.path("id");
        if (id.isMissingNode() || id.isNull() || id.asString("").isBlank()) {
            throw new CarrierException(Kind.EMPTY_RESPONSE, "ShipX answer without a shipment id");
        }
        String tracking = n.path("tracking_number").isNull() ? null : n.path("tracking_number").asString(null);
        if (tracking != null && tracking.isBlank()) {
            tracking = null;
        }
        return new ProviderParcel(id.asString(), n.path("status").asString(null), tracking);
    }

    private static String id(String providerId) {
        if (providerId == null || !providerId.matches("[0-9]{1,18}")) {
            throw new CarrierException(Kind.REJECTED, "Invalid ShipX shipment id");
        }
        return providerId;
    }

    private URI uri(String path) {
        return URI.create(baseUrl + path);
    }

    private JsonNode json(HttpResponse<byte[]> res) {
        try {
            JsonNode node = MAPPER.readTree(res.body());
            if (node == null || !node.isObject()) {
                throw new CarrierException(Kind.EMPTY_RESPONSE, "ShipX answered with a non-object body");
            }
            return node;
        } catch (tools.jackson.core.JacksonException e) {
            throw new CarrierException(Kind.UNAVAILABLE, "ShipX answered with invalid JSON", e);
        }
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder b, boolean retryEmpty) {
        return send(b, retryEmpty, false);
    }

    /** One call; an empty 2xx body is {@code EMPTY_RESPONSE} unless {@code emptyOk} (DELETE answers 204). */
    private HttpResponse<byte[]> send(HttpRequest.Builder b, boolean retryEmpty, boolean emptyOk) {
        HttpRequest req = b.timeout(requestTimeout).header("Authorization", "Bearer " + token)
                .header("Accept", "application/json, application/pdf, */*").build();
        CarrierException last = null;
        for (int attempt = 0; attempt < (retryEmpty ? 2 : 1); attempt++) {
            try {
                HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
                int s = res.statusCode();
                if (s == 401 || s == 403) {
                    throw new CarrierException(Kind.UNAVAILABLE, "ShipX refused the credentials (HTTP " + s + ")");
                }
                if (s >= 500 || s == 429) {
                    throw new CarrierException(Kind.UNAVAILABLE, "ShipX answered HTTP " + s);
                }
                if (s >= 400) {
                    throw new CarrierException(Kind.REJECTED, "ShipX rejected the request (HTTP " + s + "): " + errorText(res.body()));
                }
                if ((res.body() == null || res.body().length == 0) && !emptyOk) {
                    last = new CarrierException(Kind.EMPTY_RESPONSE, "ShipX answered HTTP " + s + " with an empty body");
                    continue;
                }
                return res;
            } catch (HttpConnectTimeoutException e) {
                throw new CarrierException(Kind.UNAVAILABLE, "ShipX is not reachable", e);
            } catch (HttpTimeoutException e) {
                throw new CarrierException(Kind.TIMEOUT, "ShipX did not answer in time", e);
            } catch (IOException e) {
                throw new CarrierException(Kind.UNAVAILABLE, "ShipX is not reachable", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CarrierException(Kind.UNAVAILABLE, "Interrupted while calling ShipX", e);
            }
        }
        throw last;
    }

    private static String errorText(byte[] body) {
        if (body == null || body.length == 0) {
            return "";
        }
        String text = new String(body, StandardCharsets.UTF_8).replaceAll("\\p{Cntrl}", " ");
        return text.length() > MAX_ERROR_TEXT ? text.substring(0, MAX_ERROR_TEXT) : text;
    }
}
