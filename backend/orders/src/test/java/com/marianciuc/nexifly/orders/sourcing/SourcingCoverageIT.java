package com.marianciuc.nexifly.orders.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Allocation;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Candidate;
import com.marianciuc.nexifly.orders.sourcing.SourcingCatalog.Warehouse;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * BL-57 coverage outside the cart (vault 39 §2.1): ERP import, T3 submit of a draft and RFQ awards use the same
 * sourcing/ranking as checkout; a reservation that fell back to ADR-012 is re-quoted before invoicing (step 4); the
 * offer-comparison facade for best-offers (§2.2). Logistic is off in tests, so prices come from the orders fallback
 * tariff on inventory's straight-line distance (50 km × 1,3 = 65 km).
 */
@AutoConfigureMockMvc
class SourcingCoverageIT extends IntegrationTest {

    static final String WH_POZ = "10000000-0000-0000-0000-0000000000b1";
    static final String WH_SZC = "10000000-0000-0000-0000-0000000000a1";

    @Autowired
    MockMvc mvc;

    JsonNode call(MockHttpServletRequestBuilder b, int expected) throws Exception {
        String body = mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    void onlyPoznan(String offerId, int qty) {
        sourcing.set(FakeOfferCatalog.AGRO, List.of(new Candidate(1, List.of(new Warehouse(WH_POZ, "POZ1", "Poznań", 50.0)),
                List.of(new Allocation(WH_POZ, offerId, qty)))));
    }

    JsonNode reserveStock(UUID orderId) {
        return json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'ReserveStock' ORDER BY seq DESC LIMIT 1", String.class, orderId)).path("payload");
    }

    String deliveryPrice(UUID orderId) {
        return jdbc.queryForObject("SELECT delivery_price_net::text FROM orders.orders WHERE id = ?", String.class, orderId);
    }

    MockHttpServletRequestBuilder importAs(UUID buyer, String body) {
        return post("/api/v1/orders/imports").header("Authorization", TestJwts.system())
                .header("X-Acting-Company-Id", buyer.toString()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    MockHttpServletRequestBuilder buyer(MockHttpServletRequestBuilder b, UUID buyer) {
        return b.header("Authorization", TestJwts.builder().userId(UUID.randomUUID()).companyId(buyer)
                .roles("PURCHASER").email("anna@test").bearer()).contentType(MediaType.APPLICATION_JSON);
    }

    @Test
    void erpImportIsSourcedAndPricedOnTheInventoryDistance() throws Exception {
        UUID buyer = UUID.randomUUID();
        onlyPoznan(FakeOfferCatalog.NPK, 10);
        JsonNode r = call(importAs(buyer, """
                {"externalRef":"ERP-SRC-1","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10}]}
                """.formatted(FakeOfferCatalog.NPK)), 201);
        UUID orderId = UUID.fromString(r.path("id").asString());

        JsonNode pa = reserveStock(orderId).path("preferredAllocation");
        assertThat(pa).hasSize(1);
        assertThat(pa.get(0).path("warehouseId").asString()).isEqualTo(WH_POZ);
        assertThat(pa.get(0).path("qty").asInt()).isEqualTo(10);
        // 250 kg → VAN_3_5T: 120 + 65 × 1,10 + 65/60 h × 55 = 251,08 → × 0,9625 (not the flat 596,27)
        assertThat(deliveryPrice(orderId)).isEqualTo("241.66");
    }

    @Test
    void submittedDraftIsSourcedAgain() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode draft = call(importAs(buyer, """
                {"externalRef":"ERP-SRC-2","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":12,"expectedUnitNet":"60.00"}]}
                """.formatted(FakeOfferCatalog.PASZA)), 201);
        assertThat(draft.path("status").asString()).isEqualTo("DRAFT");
        UUID orderId = UUID.fromString(draft.path("id").asString());
        onlyPoznan(FakeOfferCatalog.PASZA, 12);

        call(post("/api/v1/orders/{id}/submit", orderId).header("Authorization", TestJwts.builder()
                .companyId(buyer).roles("PURCHASER").email("joanna@test").bearer())
                .contentType(MediaType.APPLICATION_JSON), 200);

        JsonNode pa = reserveStock(orderId).path("preferredAllocation");
        assertThat(pa).hasSize(1);
        assertThat(pa.get(0).path("warehouseId").asString()).isEqualTo(WH_POZ);
        assertThat(pa.get(0).path("offerId").asString()).isEqualTo(FakeOfferCatalog.PASZA);
    }

    @Test
    void rfqAwardWithoutAgreedDeliveryIsSourced() {
        UUID buyer = UUID.randomUUID();
        UUID rfqId = UUID.randomUUID();
        onlyPoznan(FakeOfferCatalog.NPK, 400);
        emit("RfqAwarded", Map.of("rfqId", rfqId, "rfqNumber", "ZO/2026/11/0099", "awardId", UUID.randomUUID(),
                "buyerCompanyId", buyer, "sellerCompanyId", FakeOfferCatalog.AGRO, "deliveryLocationId", "loc-main",
                "lines", List.of(Map.of("offerId", FakeOfferCatalog.NPK, "name", "Nawóz NPK", "unit", "worek",
                        "gtin", "5901234000017", "qty", 400, "unitPriceNet", money("17.00"), "vatRate", 23))));
        UUID orderId = jdbc.queryForObject("SELECT id FROM orders.orders WHERE rfq_id = ?", UUID.class, rfqId);

        JsonNode pa = reserveStock(orderId).path("preferredAllocation");
        assertThat(pa).hasSize(1);
        assertThat(pa.get(0).path("warehouseId").asString()).isEqualTo(WH_POZ);
        // 400 × 25 kg = 10 t → 2 × TRUCK_12T (250 + 65 × 2,30 + 1,3 h × 65 = 484,00) = 968,00 → 931,70
        assertThat(deliveryPrice(orderId)).isEqualTo("931.70");
        // catalog snapshot on the RFQ line: category for the profit marts
        assertThat(jdbc.queryForObject("SELECT category_id FROM orders.order_lines WHERE order_id = ?", String.class,
                orderId)).isEqualTo("agro-fertilizers");
    }

    @Test
    void reservationFallingBackToAdr012IsRequotedBeforeInvoicing() throws Exception {
        UUID buyer = UUID.randomUUID();
        onlyPoznan(FakeOfferCatalog.NPK, 10);
        JsonNode placed = call(buyer(post("/api/v1/checkout"), buyer).header("Idempotency-Key", "ik-requote")
                .content("{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                        + "\",\"quantity\":10}],\"windows\":{},\"quoteIds\":[]}"), 201);
        UUID orderId = UUID.fromString(placed.path("orders").get(0).path("id").asString());
        assertThat(deliveryPrice(orderId)).isEqualTo("241.66");
        String total = jdbc.queryForObject("SELECT total_gross::text FROM orders.orders WHERE id = ?", String.class, orderId);

        // inventory could not honour POZ1 and reserved by ADR-012 in SZC1 (no distance known → default leg)
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant().plus(Duration.ofHours(48)),
                "allocations", List.of(Map.of("warehouseId", WH_SZC, "offerId", FakeOfferCatalog.NPK,
                        "batchNumber", "B-1", "qty", 10))));

        assertThat(orderStatus(orderId)).isEqualTo("RESERVED");
        assertThat(deliveryPrice(orderId)).isEqualTo("596.27");
        // 890,00 + 596,27 + VAT 23 % (204,70 + 137,14)
        assertThat(jdbc.queryForObject("SELECT total_gross::text FROM orders.orders WHERE id = ?", String.class, orderId))
                .isNotEqualTo(total).isEqualTo("1828.11");
        JsonNode issue = json.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'IssueInvoices'", String.class, orderId)).path("payload");
        assertThat(issue.path("delivery").path("priceNet").path("amount").asString()).isEqualTo("596.27");
        assertThat(jdbc.queryForObject("SELECT preferred_allocation FROM orders.orders WHERE id = ?", String.class, orderId))
                .contains(WH_SZC);
    }

    @Test
    void reservationHonouringThePreferenceKeepsTheQuote() throws Exception {
        UUID buyer = UUID.randomUUID();
        onlyPoznan(FakeOfferCatalog.NPK, 10);
        JsonNode placed = call(buyer(post("/api/v1/checkout"), buyer).header("Idempotency-Key", "ik-keep")
                .content("{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK
                        + "\",\"quantity\":10}],\"windows\":{},\"quoteIds\":[]}"), 201);
        UUID orderId = UUID.fromString(placed.path("orders").get(0).path("id").asString());
        String quoteId = jdbc.queryForObject("SELECT delivery_quote_id FROM orders.orders WHERE id = ?", String.class, orderId);
        emit("StockReserved", Map.of("orderId", orderId, "reservationId", UUID.randomUUID(),
                "expiresAt", clock.instant().plus(Duration.ofHours(48)),
                "allocations", List.of(Map.of("warehouseId", WH_POZ, "offerId", FakeOfferCatalog.NPK,
                        "batchNumber", "B-1", "qty", 6), Map.of("warehouseId", WH_POZ, "offerId", FakeOfferCatalog.NPK,
                        "batchNumber", "B-2", "qty", 4))));
        assertThat(deliveryPrice(orderId)).isEqualTo("241.66");
        assertThat(jdbc.queryForObject("SELECT delivery_quote_id FROM orders.orders WHERE id = ?", String.class, orderId))
                .isEqualTo(quoteId);
    }

    @Test
    void offerComparisonQuotesEachOfferWithoutStoringAndReportsQtyRuleErrors() throws Exception {
        UUID buyer = UUID.randomUUID();
        onlyPoznan(FakeOfferCatalog.NPK, 60);
        long quotesBefore = jdbc.queryForObject("SELECT count(*) FROM orders.delivery_quotes", Long.class);
        JsonNode r = call(buyer(post("/api/v1/orders/cart/offer-comparison"), buyer).content("""
                {"locationId":"loc-main","lines":[{"offerId":"%s","qty":60},{"offerId":"%s","qty":5}]}
                """.formatted(FakeOfferCatalog.NPK, FakeOfferCatalog.FOLIA)), 200);
        JsonNode npk = r.path("quotes").get(0);
        assertThat(npk.path("offerId").asString()).isEqualTo(FakeOfferCatalog.NPK);
        assertThat(npk.path("sellerCompanyId").asString()).isEqualTo(FakeOfferCatalog.AGRO.toString());
        assertThat(npk.path("unitPriceNet").asString()).isEqualTo("85.00"); // tier ≥ 50
        assertThat(npk.path("goodsNet").asString()).isEqualTo("5100.00");
        assertThat(npk.path("warehouseId").asString()).isEqualTo(WH_POZ);
        assertThat(npk.path("fallback").asBoolean()).isTrue();
        assertThat(npk.path("deliveryPriceNet").asString()).isEqualTo("465.85"); // 1,5 t TRUCK_12T 484,00 × 0,9625
        assertThat(npk.path("earliestDeliveryDate").asString()).isEqualTo("2026-11-23");
        JsonNode folia = r.path("quotes").get(1);
        assertThat(folia.path("error").asString()).isEqualTo("OFFER_QTY_RULE"); // MOQ 6
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.delivery_quotes", Long.class)).isEqualTo(quotesBefore);

        // sellers and anonymous callers are not buyers
        mvc.perform(post("/api/v1/orders/cart/offer-comparison").header("Authorization", TestJwts.builder()
                        .companyId(buyer).roles("SALES_MANAGER").bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lines\":[]}"))
                .andExpect(status().isForbidden());
    }
}
