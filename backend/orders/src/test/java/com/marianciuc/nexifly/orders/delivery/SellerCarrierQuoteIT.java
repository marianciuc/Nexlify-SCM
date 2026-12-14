package com.marianciuc.nexifly.orders.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.http.InternalTokenProvider;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.sourcing.CheckoutSourcing;
import com.marianciuc.nexifly.orders.sourcing.OfferComparisonService;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Allocation;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Candidate;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Warehouse;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;

/**
 * WS-6 §5.12–5.13 on the orders side, logistic stubbed over HTTP: only the cart group's quote asks for "Dostawa
 * własna" ({@code allowSellerCarrier}); the order copies the quote's mode; IssueInvoices / CreateShipments / order
 * events carry it; V16 defaults every existing row to the platform fleet.
 */
@AutoConfigureMockMvc
class SellerCarrierQuoteIT extends IntegrationTest {

    static final String WH_MEGA = "20000000-0000-0000-0000-0000000000a1";
    static final String WH_MEGA_2 = "20000000-0000-0000-0000-0000000000a2";

    /** Request bodies of {@code POST /api/v1/logistics/quotes}, in order. */
    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    /** {@code Authorization} headers of those requests, in order. */
    static final List<String> AUTH = new CopyOnWriteArrayList<>();
    /** Quote ids logistic answered, in order. */
    static final List<UUID> ANSWERED = new CopyOnWriteArrayList<>();
    static final HttpServer LOGISTIC;

    static {
        try {
            LOGISTIC = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        LOGISTIC.createContext("/api/v1/logistics/quotes", SellerCarrierQuoteIT::answer);
        LOGISTIC.start();
    }

    @DynamicPropertySource
    static void logistic(DynamicPropertyRegistry r) {
        r.add("nexlify.orders.logistics-url", () -> "http://127.0.0.1:" + LOGISTIC.getAddress().getPort());
        r.add("nexlify.orders.logistics-quotes-enabled", () -> "true");
    }

    /**
     * Logistic's contract (Task 13): with {@code allowSellerCarrier = true} and a seller covering the drop-off
     * (Mega-Trade here) → {@code carrier {mode SELLER, companyId, name}}, price = the seller's (§14.1: 78,48); else the
     * platform quote with {@code carrier {mode PLATFORM}}.
     */
    static void answer(HttpExchange ex) throws IOException {
        String body;
        try (InputStream in = ex.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        REQUESTS.add(body);
        AUTH.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
        UUID quoteId = UUID.randomUUID();
        ANSWERED.add(quoteId);
        boolean own = body.contains("\"allowSellerCarrier\":true")
                && body.contains("\"sellerCompanyId\":\"" + FakeOfferCatalog.MEGA + "\"");
        String response = own ? """
                {"quoteId":"%s","priceNet":{"amount":"78.48","currency":"PLN"},"soloCostNet":{"amount":"78.48","currency":"PLN"},
                 "vehicleType":"OWN","km":8.0,"earliestDeliveryDate":"2026-11-23",
                 "carrier":{"mode":"SELLER","companyId":"%s","name":"Mega-Trade"}}
                """.formatted(quoteId, FakeOfferCatalog.MEGA) : """
                {"quoteId":"%s","priceNet":{"amount":"596.27","currency":"PLN"},"soloCostNet":{"amount":"619.50","currency":"PLN"},
                 "vehicleType":"SOLO_75","quoteSource":"GRAPHHOPPER","earliestDeliveryDate":"2026-11-24",
                 "carrier":{"mode":"PLATFORM"}}
                """.formatted(quoteId);
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** The {@code nexlify-internal} client-credentials token (no Keycloak in tests). */
    static final String SYSTEM = TestJwts.system();

    @MockitoBean
    InternalTokenProvider internalTokens;

    @Autowired
    MockMvc mvc;
    @Autowired
    CheckoutSourcing checkoutSourcing;
    @Autowired
    PricingService pricing;
    @Autowired
    OfferComparisonService comparison;
    @Autowired
    DeliveryQuoteService delivery;

    UUID buyer;

    @BeforeEach
    void reset() {
        REQUESTS.clear();
        AUTH.clear();
        ANSWERED.clear();
        when(internalTokens.accessToken()).thenReturn(SYSTEM.substring("Bearer ".length()));
        buyer = UUID.randomUUID();
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID company) {
        return as(b, company, "PURCHASER");
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID company, String role) {
        return b.header("Authorization", TestJwts.builder().userId(UUID.randomUUID()).companyId(company)
                .roles(role).email("anna@test").bearer()).contentType(MediaType.APPLICATION_JSON);
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expected) throws Exception {
        return json.readTree(mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    static String folia(int qty) {
        return "\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.FOLIA + "\",\"quantity\":" + qty + "}]";
    }

    JsonNode request(int i) {
        return json.readTree(REQUESTS.get(i));
    }

    JsonNode outboxPayload(UUID orderId, String type) {
        return json.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = ? ORDER BY seq DESC LIMIT 1",
                String.class, orderId, type)).path("payload");
    }

    /** Quote + checkout of 12 × folia from Mega-Trade (inside its zone); returns the order id. */
    UUID placeSellerCarried(String key) throws Exception {
        JsonNode q = call(as(post("/api/v1/checkout/quote"), buyer).content("{\"locationId\":\"loc-main\"," + folia(12) + "}"), 200);
        String quoteId = q.path("quotes").get(0).path("quoteId").asString();
        JsonNode placed = call(as(post("/api/v1/checkout"), buyer).header("Idempotency-Key", key).content(
                "{\"locationId\":\"loc-main\"," + folia(12) + ",\"windows\":{},\"quoteIds\":[\"" + quoteId + "\"]}"), 201);
        return UUID.fromString(placed.path("orders").get(0).path("id").asString());
    }

    @Test
    void cartQuoteAllowsSellerCarrier() throws Exception {
        JsonNode q = call(as(post("/api/v1/checkout/quote"), buyer).content("{\"locationId\":\"loc-main\"," + folia(12) + "}"), 200);
        JsonNode sq = q.path("quotes").get(0);

        assertThat(request(0).path("allowSellerCarrier").asBoolean()).isTrue();
        // logistic shows the stand-alone cost (warehouse ranking) only to SYSTEM_INTERNAL, not to the buyer's token
        assertThat(AUTH).isNotEmpty().allMatch(SYSTEM::equals);
        assertThat(sq.path("price").asString()).isEqualTo("78.48");
        assertThat(sq.path("delivery").path("mode").asString()).isEqualTo("SELLER");
        assertThat(sq.path("delivery").path("carrierName").asString()).isEqualTo("Mega-Trade");
        assertThat(q.path("deliveryNet").asString()).isEqualTo("78.48");
        // the stored row is logistic's quote row id, naming the seller as carrier
        assertThat(sq.path("quoteId").asString()).isEqualTo(ANSWERED.getFirst().toString());
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT delivery_mode, carrier_company_id FROM orders.delivery_quotes WHERE id = ?", ANSWERED.getFirst());
        assertThat(row).containsEntry("delivery_mode", "SELLER").containsEntry("carrier_company_id", FakeOfferCatalog.MEGA);

        // a seller logistic does not cover (Agro-Pol) stays on the platform fleet, even when the cart asks
        JsonNode agro = call(as(post("/api/v1/checkout/quote"), buyer).content("{\"locationId\":\"loc-main\","
                + "\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK + "\",\"quantity\":10}]}"), 200);
        assertThat(request(1).path("allowSellerCarrier").asBoolean()).isTrue();
        assertThat(agro.path("quotes").get(0).path("delivery").path("mode").asString()).isEqualTo("PLATFORM");
        assertThat(agro.path("quotes").get(0).path("delivery").path("carrierName").isNull()).isTrue();
    }

    @Test
    void singleWarehouseCartOptionAllowsSellerCarrierSplitNever() throws Exception {
        sourcing.set(FakeOfferCatalog.MEGA, List.of(
                new Candidate(1, List.of(new Warehouse(WH_MEGA, "KRK1", "Kraków")),
                        List.of(new Allocation(WH_MEGA, FakeOfferCatalog.FOLIA, 12))),
                new Candidate(2, List.of(new Warehouse(WH_MEGA, "KRK1", "Kraków"), new Warehouse(WH_MEGA_2, "KRK2", "Kraków 2")),
                        List.of(new Allocation(WH_MEGA, FakeOfferCatalog.FOLIA, 6), new Allocation(WH_MEGA_2, FakeOfferCatalog.FOLIA, 6)))));
        JsonNode q = call(as(post("/api/v1/checkout/quote"), buyer).content("{\"locationId\":\"loc-main\"," + folia(12) + "}"), 200);

        assertThat(REQUESTS).hasSize(3);
        assertThat(request(0).path("allowSellerCarrier").asBoolean()).isTrue();          // one warehouse
        assertThat(request(1).has("allowSellerCarrier")).isFalse();                       // split leg 1
        assertThat(request(2).has("allowSellerCarrier")).isFalse();                       // split leg 2
        JsonNode sq = q.path("quotes").get(0);
        assertThat(sq.path("delivery").path("mode").asString()).isEqualTo("SELLER");
        assertThat(sq.path("quoteId").asString()).isEqualTo(ANSWERED.getFirst().toString());
        assertThat(sq.path("price").asString()).isEqualTo("78.48");
    }

    @Test
    void rfqAndSplitNeverAllow() {
        CurrentUser user = new CurrentUser(UUID.randomUUID(), buyer, Set.of("PURCHASER"), Set.of("BUY"));
        List<PricedLine> priced = pricing.price(buyer, List.of(new PricingService.LineInput(FakeOfferCatalog.FOLIA, 12)));

        // RFQ award / ERP import / draft submit: quoteSeller
        var rfq = checkoutSourcing.quoteSeller(buyer, FakeOfferCatalog.MEGA, "loc-main", null, priced, null);
        // ADR-012 re-quote (SourcingRequote) and offer comparison: leg without the flag
        delivery.leg(buyer, FakeOfferCatalog.MEGA, "loc-main", null, null, WH_MEGA, "", priced,
                Map.of(FakeOfferCatalog.FOLIA, 12), null);
        comparison.compare(user.companyId(), new OfferComparisonService.Request("",
                List.of(new OfferComparisonService.Line(FakeOfferCatalog.FOLIA, 12))));

        assertThat(REQUESTS).hasSize(3);
        for (int i = 0; i < REQUESTS.size(); i++) {
            assertThat(request(i).has("allowSellerCarrier")).as("request %d", i).isFalse();
        }
        assertThat(rfq.getDeliveryMode()).isEqualTo("PLATFORM");
        assertThat(rfq.getCarrierCompanyId()).isNull();
    }

    @Test
    void orderCopiesModeAndCarrier() throws Exception {
        UUID orderId = placeSellerCarried("ik-sd-1");

        assertThat(jdbc.queryForObject("SELECT delivery_mode FROM orders.orders WHERE id = ?", String.class, orderId))
                .isEqualTo("SELLER");
        assertThat(jdbc.queryForObject("SELECT delivery_price_net::text FROM orders.orders WHERE id = ?", String.class,
                orderId)).isEqualTo("78.48");
        JsonNode purchase = call(as(get("/api/v1/orders/" + orderId), buyer), 200);
        assertThat(purchase.path("delivery").path("mode").asString()).isEqualTo("SELLER");
        assertThat(purchase.path("delivery").path("carrierName").asString()).isEqualTo("Mega-Trade");
        JsonNode sales = call(as(get("/api/v1/orders/" + orderId).param("role", "seller"), FakeOfferCatalog.MEGA,
                "SALES_MANAGER"), 200);
        assertThat(sales.path("delivery").path("mode").asString()).isEqualTo("SELLER");
        assertThat(sales.path("delivery").path("carrierName").asString()).isEqualTo("Mega-Trade");
    }

    @Test
    void createShipmentsCarriesDeliveryMode() throws Exception {
        UUID orderId = placeSellerCarried("ik-sd-2");
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant().plus(Duration.ofHours(48)),
                "allocations", List.of(Map.of("warehouseId", "wh-mega", "offerId", FakeOfferCatalog.FOLIA,
                        "batchNumber", "B-1", "qty", 12))));

        JsonNode issue = outboxPayload(orderId, "IssueInvoices");
        assertThat(issue.path("expectedInvoiceKinds").toString()).isEqualTo("[\"GOODS\"]");
        assertThat(issue.path("delivery").path("priceNet").path("amount").asString()).isEqualTo("0.00");
        JsonNode deliveryLine = issue.path("lines").get(1);
        assertThat(deliveryLine.path("name").asString()).startsWith("Dostawa transportem sprzedawcy — zamówienie ZAM/");
        assertThat(deliveryLine.path("unitPriceNet").path("amount").asString()).isEqualTo("78.48");
        assertThat(deliveryLine.path("commissionRatePct").asDouble()).isZero();
        assertThat(deliveryLine.path("unit").asString()).isEqualTo("usł.");

        // the GOODS invoice alone completes INVOICING: no TRANSPORT invoice is awaited
        emit("InvoiceIssued", Map.of("orderId", orderId, "invoiceId", UUID.randomUUID(), "invoiceNumber", "FV/GOODS",
                "kind", "GOODS", "gross", money("716.45"), "dueAt", clock.instant()));
        assertThat(orderStatus(orderId)).isEqualTo("AWAITING_PAYMENT");
        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("716.45"),
                "completedAt", clock.instant()));
        assertThat(sagaStep(orderId)).isEqualTo("FULFILLING");

        JsonNode create = outboxPayload(orderId, "CreateShipments");
        assertThat(create.path("deliveryMode").asString()).isEqualTo("SELLER");
        assertThat(create.path("quoteId").asString()).isEqualTo(ANSWERED.getFirst().toString());
    }

    @Test
    void orderEventsCarryDeliveryMode() throws Exception {
        UUID orderId = placeSellerCarried("ik-sd-3");
        assertThat(outboxPayload(orderId, "OrderSubmitted").path("deliveryMode").asString()).isEqualTo("SELLER");
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "allocations", List.of(Map.of("warehouseId", "wh-mega", "offerId", FakeOfferCatalog.FOLIA, "qty", 12))));
        assertThat(outboxPayload(orderId, "OrderStatusChanged").path("deliveryMode").asString()).isEqualTo("SELLER");

        // a platform-carried order says so too
        JsonNode placed = call(as(post("/api/v1/checkout"), buyer).header("Idempotency-Key", "ik-sd-4").content(
                "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                        + "\",\"quantity\":10}],\"windows\":{},\"quoteIds\":[]}"), 201);
        UUID platformOrder = UUID.fromString(placed.path("orders").get(0).path("id").asString());
        assertThat(outboxPayload(platformOrder, "OrderSubmitted").path("deliveryMode").asString()).isEqualTo("PLATFORM");
    }

    @Test
    void v16DefaultsPlatform() {
        assertThat(jdbc.queryForObject("""
                SELECT column_default FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name = 'orders' AND column_name = 'delivery_mode'
                """, String.class)).contains("PLATFORM");
        assertThat(jdbc.queryForObject("""
                SELECT column_default FROM information_schema.columns
                WHERE table_schema = 'orders' AND table_name = 'delivery_quotes' AND column_name = 'delivery_mode'
                """, String.class)).contains("PLATFORM");
        UUID id = UUID.randomUUID();
        // a row written the pre-WS-6 way (no mode, no carrier) is a platform quote
        jdbc.update("""
                INSERT INTO orders.delivery_quotes (id, buyer_company_id, seller_company_id, location_id, price_net,
                    solo_cost_net, vehicle, fallback, earliest_date, valid_until, created_at)
                VALUES (?, ?, ?, 'loc', 1.00, 1.00, 'x', false, DATE '2026-11-23', now(), now())
                """, id, buyer, FakeOfferCatalog.AGRO);
        assertThat(jdbc.queryForMap("SELECT delivery_mode, carrier_company_id FROM orders.delivery_quotes WHERE id = ?", id))
                .containsEntry("delivery_mode", "PLATFORM").containsEntry("carrier_company_id", null);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders.delivery_quotes SET delivery_mode = 'TRUCKER' WHERE id = ?", id))
                .hasMessageContaining("ck_delivery_quotes_delivery_mode");
    }
}
