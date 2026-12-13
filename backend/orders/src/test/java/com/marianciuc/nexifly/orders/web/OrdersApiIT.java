package com.marianciuc.nexifly.orders.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.test.TestJwts;

import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * Controller shape tests against the frontend TS types (map §4) + IDOR, idempotency, error codes. Real Spring
 * MVC + security filter chain + PostgreSQL; identity via a Keycloak-shaped bearer JWT ({@code TestJwts}).
 */
@AutoConfigureMockMvc
class OrdersApiIT extends IntegrationTest {

    static final Set<String> PURCHASE_ORDER_REQUIRED = Set.of("id", "number", "checkoutGroupId", "status", "riskReview",
            "seller", "placedAt", "placedBy", "location", "window", "lines", "goodsNet", "deliveryNet", "vat",
            "totalGross", "paidGross", "paymentDueAt", "invoices", "history", "delivery");
    static final Set<String> PURCHASE_ORDER_OPTIONAL = Set.of("shipment", "pod", "dispute", "cancelReason", "paymentFailure",
            "importFlags");
    static final Set<String> SALES_ORDER_EXTRA = Set.of("buyer", "stage", "readyBy", "pickupTrip", "goodsIssue",
            "commissionPct", "costAdjustment", "disputeClaim", "sellerResponse", "sellerCancel");
    static final Set<String> LINE = Set.of("offerId", "masterProductId", "productName", "gtin", "quantity", "unit",
            "unitPrice", "priceSource", "lineNet");

    @Autowired
    MockMvc mvc;

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String roles) {
        return b.header("Authorization", TestJwts.builder().userId(UUID.randomUUID()).companyId(tenant)
                        .roles(roles.split(",")).email("anna@test").bearer())
                .contentType(MediaType.APPLICATION_JSON);
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expectedStatus) throws Exception {
        String body = mvc.perform(b).andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    static Set<String> keys(JsonNode n) {
        Set<String> k = new LinkedHashSet<>();
        Iterator<String> it = n.propertyNames().iterator();
        it.forEachRemaining(k::add);
        return k;
    }

    static void assertPurchaseOrderShape(JsonNode o) {
        assertThat(keys(o)).containsAll(PURCHASE_ORDER_REQUIRED);
        Set<String> allowed = new LinkedHashSet<>(PURCHASE_ORDER_REQUIRED);
        allowed.addAll(PURCHASE_ORDER_OPTIONAL);
        assertThat(allowed).containsAll(keys(o));
        assertThat(keys(o.path("seller"))).containsExactlyInAnyOrder("id", "name", "city", "nip", "score");
        assertThat(keys(o.path("location"))).containsExactlyInAnyOrder("id", "name", "address", "city", "hasGeo");
        assertThat(keys(o.path("window"))).containsExactlyInAnyOrder("start", "end");
        assertThat(keys(o.path("lines").get(0))).containsExactlyInAnyOrderElementsOf(LINE);
        assertThat(o.path("totalGross").asString()).matches("\\d+\\.\\d{2}");
        assertThat(o.path("lines").get(0).path("unitPrice").isString()).isTrue();
        assertThat(keys(o.path("history").get(0))).containsExactlyInAnyOrder("status", "at", "note");
    }

    String placeBody(String... offerQty) {
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < offerQty.length; i += 2) {
            if (!lines.isEmpty()) lines.append(',');
            lines.append("{\"offerId\":\"").append(offerQty[i]).append("\",\"quantity\":").append(offerQty[i + 1]).append('}');
        }
        return "{\"locationId\":\"loc-main\",\"lines\":[" + lines + "],\"windows\":{},\"quoteIds\":[]}";
    }

    JsonNode place(UUID buyer, String key, String body, int expected) throws Exception {
        return call(as(post("/api/v1/checkout"), buyer, "PURCHASER").header("Idempotency-Key", key).content(body), expected);
    }

    // ------------------------------------------------------------------------------------ checkout

    @Test
    void checkoutSplitsPerSellerAndIsIdempotent() throws Exception {
        UUID buyer = UUID.randomUUID();
        String body = placeBody(FakeOfferCatalog.NPK, "10", FakeOfferCatalog.FOLIA, "12");
        JsonNode r = place(buyer, "ik-1", body, 201);
        assertThat(keys(r)).containsExactlyInAnyOrder("checkoutGroupId", "orders");
        assertThat(r.path("orders")).hasSize(2); // T-ORD-03: one order per seller
        r.path("orders").forEach(OrdersApiIT::assertPurchaseOrderShape);
        JsonNode agro = r.path("orders").get(0).path("seller").path("id").asString().equals(FakeOfferCatalog.AGRO.toString())
                ? r.path("orders").get(0) : r.path("orders").get(1);
        assertThat(agro.path("goodsNet").asString()).isEqualTo("890.00");
        assertThat(agro.path("status").asString()).isEqualTo("SUBMITTED");

        JsonNode again = place(buyer, "ik-1", body, 200); // T-ORD-04
        assertThat(again.path("checkoutGroupId").asString()).isEqualTo(r.path("checkoutGroupId").asString());
        JsonNode conflict = place(buyer, "ik-1", placeBody(FakeOfferCatalog.NPK, "11"), 409);
        assertThat(conflict.path("code").asString()).isEqualTo("IDEMPOTENCY_CONFLICT");

        JsonNode group = call(as(get("/api/v1/checkout/" + r.path("checkoutGroupId").asString() + "/orders"), buyer, "PURCHASER"), 200);
        assertThat(group).hasSize(2);
        call(as(get("/api/v1/checkout/" + r.path("checkoutGroupId").asString() + "/orders"), UUID.randomUUID(), "PURCHASER"), 404);
    }

    @Test
    void quoteShapeAndErrors() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode q = call(as(post("/api/v1/checkout/quote"), buyer, "PURCHASER").content(
                "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK + "\",\"quantity\":2}]}"), 200);
        assertThat(keys(q)).containsExactlyInAnyOrder("quotes", "goodsNet", "deliveryNet", "totalNet", "vat", "totalGross");
        JsonNode sq = q.path("quotes").get(0);
        assertThat(keys(sq)).containsExactlyInAnyOrder("quoteId", "sellerId", "sellerName", "sellerCity", "linesCount",
                "vehicle", "earliestDate", "windows", "defaultWindowId", "price", "fallback", "validUntil", "details",
                "sourcingOptions", "delivery");
        assertThat(keys(sq.path("windows").get(0))).containsExactlyInAnyOrder("id", "start", "end", "risk", "surcharge", "available");
        assertThat(keys(sq.path("details"))).contains("handlingUnits", "vehicle", "route", "savingsPercent");
        assertThat(q.path("goodsNet").asString()).isEqualTo("178.00");

        JsonNode qty = call(as(post("/api/v1/checkout/quote"), buyer, "PURCHASER").content(
                "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.FOLIA + "\",\"quantity\":7}]}"), 422);
        assertThat(qty.path("code").asString()).isEqualTo("OFFER_QTY_RULE");
        call(as(post("/api/v1/checkout/quote"), buyer, "SALES_MANAGER").content("{\"lines\":[]}"), 403);
    }

    @Test
    void staleQuoteWithBigChangeReturns409WithChanges() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode q = call(as(post("/api/v1/checkout/quote"), buyer, "PURCHASER").content(
                "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK + "\",\"quantity\":2}]}"), 200);
        String quoteId = q.path("quotes").get(0).path("quoteId").asString();
        jdbc.update("UPDATE orders.delivery_quotes SET price_net = 500.00, valid_until = ? WHERE id = ?::uuid",
                java.sql.Timestamp.from(clock.instant().minusSeconds(1)), quoteId);
        String body = "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                + "\",\"quantity\":2}],\"windows\":{},\"quoteIds\":[\"" + quoteId + "\"]}";
        JsonNode err = place(buyer, "ik-q", body, 409);
        assertThat(err.path("code").asString()).isEqualTo("DELIVERY_QUOTE_CHANGED");
        assertThat(err.path("correlationId").isMissingNode()).isFalse();
        assertThat(keys(err.path("changes").get(0))).containsExactlyInAnyOrder("sellerId", "sellerName", "oldPrice", "newPrice");
        assertThat(err.path("changes").get(0).path("oldPrice").asString()).isEqualTo("500.00");
        String accepted = "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                + "\",\"quantity\":2}],\"windows\":{},\"quoteIds\":[\"" + quoteId + "\"],\"acceptChangedQuote\":true}";
        place(buyer, "ik-q2", accepted, 201);
    }

    // ------------------------------------------------------------------------------------ orders

    @Test
    void buyerAndSellerProjectionsWithIdor() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode r = place(buyer, "ik-2", placeBody(FakeOfferCatalog.FOLIA, "12"), 201);
        String id = r.path("orders").get(0).path("id").asString();

        JsonNode list = call(as(get("/api/v1/orders").param("role", "buyer"), buyer, "PURCHASER"), 200);
        assertThat(list.isArray()).isTrue();
        assertThat(list).hasSize(1);
        assertPurchaseOrderShape(list.get(0));

        JsonNode sales = call(as(get("/api/v1/orders/" + id).param("role", "seller"), FakeOfferCatalog.MEGA, "SALES_MANAGER"), 200);
        assertThat(keys(sales)).containsAll(SALES_ORDER_EXTRA).containsAll(PURCHASE_ORDER_REQUIRED);
        assertThat(sales.path("stage").asString()).isEqualTo("new");
        assertThat(keys(sales.path("buyer"))).containsExactlyInAnyOrder("name", "legalName", "nip", "address");
        assertThat(keys(sales.path("lines").get(0))).contains("allocations");
        assertThat(sales.path("commissionPct").isNumber()).isTrue();
        assertThat(sales.has("costAdjustment")).isTrue();
        assertThat(sales.path("costAdjustment").isNull()).isTrue();

        JsonNode sellerList = call(as(get("/api/v1/orders").param("role", "seller"), FakeOfferCatalog.MEGA, "SALES_MANAGER"), 200);
        assertThat(sellerList.isArray()).isTrue();

        // T-ORD-08: foreign tenant → 404; the seller cannot read the buyer projection
        JsonNode foreign = call(as(get("/api/v1/orders/" + id), UUID.randomUUID(), "PURCHASER"), 404);
        assertThat(foreign.path("code").asString()).isEqualTo("NOT_FOUND");
        call(as(get("/api/v1/orders/" + id), FakeOfferCatalog.MEGA, "SALES_MANAGER"), 404);
        call(as(get("/api/v1/orders/" + id).param("role", "seller"), buyer, "SALES_MANAGER"), 404);
        // platform role reads every order
        call(as(get("/api/v1/orders/" + id), null, "PLATFORM_MODERATOR"), 200);
        // no identity → 401
        mvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void cancelFlowsAndInvalidTransition() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode r = place(buyer, "ik-3", placeBody(FakeOfferCatalog.NPK, "1", FakeOfferCatalog.FOLIA, "6"), 201);
        String agroOrder = null;
        String megaOrder = null;
        for (JsonNode o : r.path("orders")) {
            if (o.path("seller").path("id").asString().equals(FakeOfferCatalog.AGRO.toString())) agroOrder = o.path("id").asString();
            else megaOrder = o.path("id").asString();
        }
        JsonNode cancelled = call(as(post("/api/v1/orders/" + agroOrder + "/cancel"), buyer, "PURCHASER")
                .content("{\"reason\":\"demandChanged\"}"), 200);
        assertPurchaseOrderShape(cancelled);
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("cancelReason").asString()).isEqualTo("demandChanged");
        assertThat(outbox(UUID.fromString(agroOrder))).contains("inventory-commands:ReleaseReservation");

        JsonNode again = call(as(post("/api/v1/orders/" + agroOrder + "/cancel"), buyer, "PURCHASER")
                .content("{\"reason\":\"other\"}"), 409);
        assertThat(again.path("code").asString()).isEqualTo("ORDER_INVALID_TRANSITION");
        assertThat(again.path("correlationId").asString()).isNotBlank();

        // seller cancel → 204, visible as sellerCancel in the seller projection
        mvc.perform(as(post("/api/v1/orders/" + megaOrder + "/cancel"), FakeOfferCatalog.MEGA, "SALES_MANAGER")
                .content("{\"reason\":\"outOfStock\",\"message\":\"Brak\",\"actor\":\"SELLER\"}"))
                .andExpect(status().isNoContent());
        JsonNode sales = call(as(get("/api/v1/orders/" + megaOrder).param("role", "seller"), FakeOfferCatalog.MEGA, "SALES_MANAGER"), 200);
        assertThat(sales.path("stage").asString()).isEqualTo("cancelled");
        assertThat(keys(sales.path("sellerCancel"))).containsExactlyInAnyOrder("reason", "message", "at");

        // confirm on a cancelled order → 409
        JsonNode confirm = call(as(patch("/api/v1/orders/" + agroOrder + "/confirm"), buyer, "PURCHASER"), 409);
        assertThat(confirm.path("code").asString()).isEqualTo("ORDER_INVALID_TRANSITION");
    }

    // ------------------------------------------------------------------------------------ disputes

    UUID deliveredOrder(UUID buyer) throws Exception {
        JsonNode r = place(buyer, "ik-d-" + UUID.randomUUID(), placeBody(FakeOfferCatalog.NPK, "4"), 201);
        UUID orderId = UUID.fromString(r.path("orders").get(0).path("id").asString());
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(), "expiresAt", clock.instant(),
                "allocations", List.of(Map.of("warehouseId", "wh-agro", "offerId", FakeOfferCatalog.NPK, "batchNumber", "B1", "qty", 4))));
        emit("InvoiceIssued", Map.of("orderId", orderId, "invoiceId", UUID.randomUUID(), "invoiceNumber", "FV/1", "kind", "GOODS", "gross", money("437.88")));
        emit("InvoiceIssued", Map.of("orderId", orderId, "invoiceId", UUID.randomUUID(), "invoiceNumber", "FV/2", "kind", "TRANSPORT", "gross", money("733.41")));
        emit("OrderPaymentCompleted", Map.of("orderId", orderId, "paidTotal", money("1171.29")));
        UUID sh = UUID.randomUUID();
        emit("ShipmentsCreated", Map.of("orderId", orderId, "shipments", List.of(Map.of("shipmentId", sh, "warehouseId", "wh-agro"))));
        emit("ShipmentPickedUp", Map.of("orderId", orderId, "shipmentId", sh));
        emit("ShipmentDelivered", Map.of("orderId", orderId, "shipmentId", sh, "inFull", true, "withinWindow", true,
                "receivedBy", "Jan Kowalski", "podId", "POD-9"));
        assertThat(orderStatus(orderId)).isEqualTo("DELIVERED");
        return orderId;
    }

    @Test
    void disputeLifecycleBuyerSellerModerator() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID orderId = deliveredOrder(buyer);
        JsonNode order = call(as(post("/api/v1/orders/" + orderId + "/disputes"), buyer, "PURCHASER").content(
                "{\"orderId\":\"" + orderId + "\",\"reason\":\"damage\",\"offerId\":\"" + FakeOfferCatalog.NPK
                        + "\",\"quantity\":2,\"description\":\"Rozdarte worki\",\"attachments\":[\"a.jpg\"]}"), 200);
        assertPurchaseOrderShape(order);
        assertThat(order.path("status").asString()).isEqualTo("DISPUTED");
        String number = order.path("dispute").path("number").asString();
        assertThat(number).matches("SPR/\\d{4}/\\d{2}/\\d{4}");
        assertThat(order.path("dispute").path("claimGross").asString()).isEqualTo("218.94");

        JsonNode dup = call(as(post("/api/v1/orders/" + orderId + "/disputes"), buyer, "PURCHASER").content(
                "{\"orderId\":\"" + orderId + "\",\"reason\":\"other\",\"offerId\":\"x\",\"quantity\":1,\"description\":\"\",\"attachments\":[]}"), 409);
        assertThat(dup.path("code").asString()).isEqualTo("DISPUTE_EXISTS");

        mvc.perform(as(post("/api/v1/orders/" + orderId + "/dispute/response"), FakeOfferCatalog.AGRO, "SALES_MANAGER")
                .content("{\"position\":\"credit\",\"comment\":\"Zgoda na korektę\",\"attachments\":[]}"))
                .andExpect(status().isNoContent());

        JsonNode buyerList = call(as(get("/api/v1/disputes").param("role", "buyer"), buyer, "PURCHASER"), 200);
        assertThat(buyerList).hasSize(1);
        assertThat(keys(buyerList.get(0))).containsExactlyInAnyOrder("id", "number", "status", "reason", "orderId",
                "orderNumber", "hasOrder", "sellerName", "productName", "quantity", "unit", "claimGross",
                "resolutionGross", "correctionNumber", "openedAt", "updatedAt", "buyerPhotos", "description",
                "resolvedAt", "moderator", "sellerStatement", "delivery", "messages");
        assertThat(buyerList.get(0).path("status").asString()).isEqualTo("UNDER_REVIEW");

        String encoded = number.replace("/", "%2F");
        JsonNode detail = call(as(get(java.net.URI.create("/api/v1/disputes/" + encoded)), buyer, "PURCHASER"), 200);
        assertThat(keys(detail)).containsExactlyInAnyOrder("dispute", "order");
        call(as(get(java.net.URI.create("/api/v1/disputes/" + encoded)), UUID.randomUUID(), "PURCHASER"), 404);

        JsonNode msg = call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/messages")), buyer, "PURCHASER")
                .content("{\"text\":\"Proszę o szybką decyzję\"}"), 200);
        assertThat(keys(msg)).containsExactlyInAnyOrder("id", "author", "role", "at", "text");
        assertThat(msg.path("role").asString()).isEqualTo("buyer");

        JsonNode admin = call(as(get("/api/v1/disputes").param("orderId", orderId.toString()), null, "PLATFORM_MODERATOR"), 200);
        assertThat(admin).hasSize(1);
        assertThat(keys(admin.get(0))).contains("id", "number", "orderId", "orderNumber", "buyer", "seller", "reason",
                "status", "buyerStatement", "claimQuantity", "claimAmount", "buyerPhotos", "invoice", "openedAt", "slaDueAt");
        assertThat(keys(admin.get(0).path("invoice").path("line"))).containsExactlyInAnyOrder("name", "quantity",
                "unitPriceNet", "vatRate", "net", "vat", "gross");
        assertThat(admin.get(0).path("sellerProposal").asString()).isEqualTo("CREDIT");

        call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/assign")), null, "PLATFORM_MODERATOR").content("{\"assignee\":\"Ewa M.\"}"), 200);
        call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/resolution")), buyer, "PURCHASER")
                .content("{\"decision\":\"CREDIT\",\"amount\":\"100.00\",\"justification\":\"x\"}"), 403);
        JsonNode resolved = call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/resolution")), null, "PLATFORM_MODERATOR")
                .content("{\"decision\":\"CREDIT\",\"amount\":\"100.00\",\"justification\":\"Częściowa korekta\"}"), 200);
        assertThat(resolved.path("status").asString()).isEqualTo("RESOLVED_CREDIT");
        assertThat(keys(resolved.path("resolution"))).contains("decision", "amount", "justification", "resolvedAt", "resolvedBy");
        assertThat(orderStatus(orderId)).isEqualTo("COMPLETED");
        assertThat(outbox(orderId)).contains("billing-commands:IssueCreditNote", "order-events:OrderCompleted");
        assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id=? AND event_type='IssueCreditNote'",
                String.class, orderId).replace(" ", "")).contains("\"disputeNumber\":\"" + number + "\"");

        JsonNode twice = call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/resolution")), null, "PLATFORM_MODERATOR")
                .content("{\"decision\":\"ACCEPT\",\"amount\":\"0\",\"justification\":\"\"}"), 409);
        assertThat(twice.path("code").asString()).isEqualTo("DISPUTE_NOT_OPEN");

        JsonNode stats = call(as(get("/api/v1/disputes/stats"), null, "PLATFORM_MODERATOR"), 200);
        assertThat(keys(stats)).containsExactlyInAnyOrder("open", "overdue", "avgResolutionHours",
                "avgResolutionDeltaHours", "amountOpen", "creditsThisMonth", "creditsAmountThisMonth");
    }

    @Test
    void disputeWindowAndConfirmReceipt() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID late = deliveredOrder(buyer);
        clock.advance(Duration.ofHours(73));
        JsonNode closed = call(as(post("/api/v1/orders/" + late + "/disputes"), buyer, "PURCHASER").content(
                "{\"orderId\":\"" + late + "\",\"reason\":\"damage\",\"offerId\":\"x\",\"quantity\":1,\"description\":\"\",\"attachments\":[]}"), 409);
        assertThat(closed.path("code").asString()).isEqualTo("DISPUTE_WINDOW_CLOSED");

        UUID ok = deliveredOrder(buyer);
        JsonNode done = call(as(patch("/api/v1/orders/" + ok + "/confirm"), buyer, "PURCHASER"), 200);
        assertThat(done.path("status").asString()).isEqualTo("COMPLETED");
    }

    // ------------------------------------------------------------------------------------ risk reviews

    @Test
    void riskReviewQueueApproveAndReject() throws Exception {
        UUID buyer = UUID.randomUUID();
        jdbc.update("INSERT INTO orders.company_risk (company_id, tier, score, age_days, computed_at) VALUES (?, 'D', 20, 400, ?)",
                buyer, java.sql.Timestamp.from(clock.instant()));
        JsonNode r = place(buyer, "ik-r", placeBody(FakeOfferCatalog.NPK, "1", FakeOfferCatalog.FOLIA, "6"), 201);
        for (JsonNode o : r.path("orders")) {
            assertThat(o.path("status").asString()).isEqualTo("DRAFT");
            assertThat(o.path("riskReview").asBoolean()).isTrue();
        }
        String first = r.path("orders").get(0).path("id").asString();
        String second = r.path("orders").get(1).path("id").asString();
        assertThat(outbox(UUID.fromString(first))).containsExactly("order-events:OrderRiskReviewRequested");

        call(as(get("/api/v1/risk/reviews"), buyer, "PURCHASER"), 403);
        JsonNode list = call(as(get("/api/v1/risk/reviews"), null, "FINANCE_OFFICER"), 200);
        JsonNode review = null;
        for (JsonNode n : list) if (n.path("orderId").asString().equals(first)) review = n;
        assertThat(review).isNotNull();
        assertThat(keys(review)).contains("id", "orderId", "orderNumber", "buyer", "sellerName", "amountGross", "rules",
                "factors", "factorRows", "heldAt", "status", "source");
        assertThat(keys(review.path("buyer"))).containsExactlyInAnyOrder("companyId", "name", "nip", "tier", "score",
                "creditLimit", "debt", "paymentMethod");
        assertThat(review.path("rules").get(0).path("code").asString()).isEqualTo("R1");
        String reviewId = review.path("id").asString().replace("/", "%2F");

        JsonNode approved = call(as(post(java.net.URI.create("/api/v1/risk/reviews/" + reviewId + "/approve")), null, "FINANCE_OFFICER")
                .content("{\"condition\":\"NONE\",\"comment\":\"ok\"}"), 200);
        assertThat(approved.path("status").asString()).isEqualTo("APPROVED");
        assertThat(keys(approved.path("decision"))).contains("at", "by", "comment");
        assertThat(orderStatus(UUID.fromString(first))).isEqualTo("SUBMITTED");
        assertThat(outbox(UUID.fromString(first))).contains("inventory-commands:ReserveStock");
        call(as(post(java.net.URI.create("/api/v1/risk/reviews/" + reviewId + "/approve")), null, "FINANCE_OFFICER")
                .content("{\"condition\":\"NONE\",\"comment\":\"ok\"}"), 409);

        JsonNode rejected = call(as(post("/api/v1/risk/reviews/" + second + "/reject"), null, "PLATFORM_MODERATOR")
                .content("{\"reason\":\"CREDIT_LIMIT\",\"message\":\"Za duże ryzyko\"}"), 200);
        assertThat(rejected.path("status").asString()).isEqualTo("REJECTED");
        assertThat(orderStatus(UUID.fromString(second))).isEqualTo("CANCELLED");

        JsonNode stats = call(as(get("/api/v1/risk/reviews/stats"), null, "FINANCE_OFFICER"), 200);
        assertThat(keys(stats)).containsExactlyInAnyOrder("medianDecisionMinutes", "medianDeltaMinutes", "approved7d", "decided7d");
    }

    @Test
    void tooManyUnpaidOrdersRejectsCheckout() throws Exception {
        UUID buyer = UUID.randomUUID();
        for (int i = 0; i < 3; i++) {
            JsonNode r = place(buyer, "ik-u" + i, placeBody(FakeOfferCatalog.NPK, "1"), 201);
            UUID id = UUID.fromString(r.path("orders").get(0).path("id").asString());
            jdbc.update("UPDATE orders.orders SET status='AWAITING_PAYMENT' WHERE id=?", id);
        }
        JsonNode err = place(buyer, "ik-u9", placeBody(FakeOfferCatalog.NPK, "1"), 422);
        assertThat(err.path("code").asString()).isEqualTo("ORDER_RISK_TOO_MANY_UNPAID");
    }

    @Test
    void disputeRefundCancelsWithoutWaitingForManualRefund() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID orderId = deliveredOrder(buyer);
        JsonNode order = call(as(post("/api/v1/orders/" + orderId + "/disputes"), buyer, "PURCHASER").content(
                "{\"orderId\":\"" + orderId + "\",\"reason\":\"shortage\",\"offerId\":\"" + FakeOfferCatalog.NPK
                        + "\",\"quantity\":4,\"description\":\"Brak\",\"attachments\":[]}"), 200);
        String encoded = order.path("dispute").path("number").asString().replace("/", "%2F");
        JsonNode resolved = call(as(post(java.net.URI.create("/api/v1/disputes/" + encoded + "/resolution")), null, "PLATFORM_MODERATOR")
                .content("{\"decision\":\"REFUND\",\"amount\":\"0\",\"justification\":\"Zwrot\"}"), 200);
        assertThat(resolved.path("status").asString()).isEqualTo("RESOLVED_REFUND");
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(outbox(orderId)).contains("billing-commands:IssueCreditNote", "billing-commands:RefundPayment");
        // billing turns DISPUTE refunds into a manual task: the saga must not wait for / time out on RefundCompleted
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT deadline_at FROM orders.order_saga WHERE order_id=?", java.sql.Timestamp.class, orderId)).isNull();
        emit("RefundCompleted", Map.of("orderId", orderId, "amount", money("1171.29"))); // days later: harmless
        assertThat(sagaStep(orderId)).isEqualTo("DONE");
    }
}
