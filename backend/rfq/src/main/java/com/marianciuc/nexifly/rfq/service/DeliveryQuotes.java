package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.DeliveryEstimator;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Delivery quote of a bid / of a planned award order (note 23 §4.1, §4.3 step 3): logistic
 * {@code POST /api/v1/logistics/quotes} through {@link InternalRestClients#forService} (the seller's or buyer's JWT
 * inside their request, {@code SYSTEM_INTERNAL} outside one), with its own timeout ({@code nexlify.rfq.logistics-timeout},
 * 2 s like the orders checkout quote). Logistic unavailable / timing out / answering without a price →
 * {@link DeliveryEstimator} formula flagged {@code estimated = true}; the bid is never refused for a missing quote.
 * The request follows the orders contract ({@code QuoteService} in logistic): rfq has no weights, so
 * {@code totalWeightKg} = estimated pallets × 600 kg (one EUR pallet in logistic's load-by-weight model).
 */
@Component
public class DeliveryQuotes {

    private static final Logger log = LoggerFactory.getLogger(DeliveryQuotes.class);
    static final double KG_PER_PALLET = 600;

    private final RestClient logistic;

    @Autowired
    public DeliveryQuotes(InternalRestClients clients,
                          @Value("${nexlify.rfq.logistics-url:${LOGISTIC_SERVICE_URL:http://localhost:8084}}") String url,
                          @Value("${nexlify.rfq.logistics-quotes-enabled:true}") boolean enabled,
                          @Value("${nexlify.rfq.logistics-timeout:2s}") Duration timeout) {
        this(enabled ? clients.builder().requestFactory(factory(timeout)).baseUrl(url).build() : null);
    }

    DeliveryQuotes(RestClient logistic) {
        this.logistic = logistic;
    }

    /** Estimator only (unit tests, quotes disabled). */
    public static DeliveryQuotes estimatorOnly() {
        return new DeliveryQuotes((RestClient) null);
    }

    /** Offered line of the quote: value = net goods value in grosze (pallet estimate and the per-line split). */
    public record Line(String rfqLineId, String offerId, BigDecimal quantity, long value) {
    }

    /**
     * @param warehouseId pickup warehouse chosen in the bid ({@code ""}/null → logistic takes the seller's first one)
     * @param locationId  buyer delivery location of the tender (users location id)
     */
    public record Request(Company seller, Company buyer, String warehouseId, String locationId, List<Line> lines) {
    }

    public Bid.Delivery quote(Request r) {
        List<DeliveryEstimator.LineValue> values = r.lines().stream()
                .map(l -> new DeliveryEstimator.LineValue(l.rfqLineId(), l.value())).toList();
        if (logistic != null && !values.isEmpty()) {
            try {
                JsonNode res = logistic.post().uri("/api/v1/logistics/quotes").body(body(r, values))
                        .retrieve().body(JsonNode.class);
                String price = res == null ? null : Cents.normalize(res.path("priceNet").asString(""));
                if (price != null) {
                    String quoteId = res.path("quoteId").asString("");
                    return DeliveryEstimator.fromLogistics(values, res.path("km").asInt(0), Cents.of(price),
                            quoteId.isBlank() ? null : quoteId, res.path("quoteSource").asString("LOGISTIC"));
                }
                log.info("logistic quote without priceNet for seller {}: estimator", r.seller().id());
            } catch (RuntimeException e) {
                log.info("logistic quote unavailable for seller {} ({}): estimator", r.seller().id(), e.getMessage());
            }
        }
        return DeliveryEstimator.quote(r.seller().city(), BuyerRfqService.deliveryCity(r.buyer()), values);
    }

    static Map<String, Object> body(Request r, List<DeliveryEstimator.LineValue> values) {
        Map<String, Object> dropOff = new LinkedHashMap<>();
        String locationId = !BuyerRfqService.missingLocation(r.locationId()) ? r.locationId() : r.buyer().locationId();
        if (!BuyerRfqService.missingLocation(locationId)) {
            dropOff.put("locationId", locationId);
        }
        String address = address(r.buyer());
        if (!address.isBlank()) {
            dropOff.put("address", address);
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Line l : r.lines()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("offerId", l.offerId() == null ? "" : l.offerId());
            m.put("qty", l.quantity() == null ? BigDecimal.ZERO : l.quantity());
            lines.add(m);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sellerCompanyId", r.seller().id());
        body.put("buyerCompanyId", r.buyer().id());
        body.put("pickupWarehouseId", r.warehouseId() == null ? "" : r.warehouseId());
        body.put("lines", lines);
        body.put("dropOff", dropOff);
        body.put("totalWeightKg", DeliveryEstimator.pallets(values) * KG_PER_PALLET);
        return body;
    }

    private static String address(Company buyer) {
        String street = buyer.locationAddress() == null ? "" : buyer.locationAddress().trim();
        String city = BuyerRfqService.deliveryCity(buyer);
        city = city == null ? "" : city.trim();
        if (street.isEmpty()) {
            return city;
        }
        return city.isEmpty() || street.contains(city) ? street : street + ", " + city;
    }

    private static JdkClientHttpRequestFactory factory(Duration timeout) {
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(timeout).build());
        f.setReadTimeout(timeout);
        return f;
    }
}
