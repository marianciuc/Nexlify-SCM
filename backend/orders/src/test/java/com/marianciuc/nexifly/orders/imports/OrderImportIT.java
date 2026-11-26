package com.marianciuc.nexifly.orders.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/**
 * {@code POST /api/v1/orders/imports} (F-42, note 08 §7 T1/T2, flow 44): system identity + X-Acting-Company-Id,
 * server-side pricing, idempotency by external ref, DRAFT on price mismatch / review, saga start otherwise.
 */
@AutoConfigureMockMvc
class OrderImportIT extends IntegrationTest {

    static final String SYSTEM_USER = "00000000-0000-0000-0000-00000000000b";

    @Autowired
    MockMvc mvc;

    MockHttpServletRequestBuilder system(UUID acting, String body) {
        MockHttpServletRequestBuilder b = post("/api/v1/orders/imports").header("X-User-Id", SYSTEM_USER)
                .header("X-User-Roles", "SYSTEM_INTERNAL").contentType(MediaType.APPLICATION_JSON).content(body);
        if (acting != null) b.header("X-Acting-Company-Id", acting.toString());
        return b;
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expected) throws Exception {
        String body = mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    @Test
    void specBodyCreatesSubmittedOrderWithServerPricesAndStartsSaga() throws Exception {
        UUID buyer = UUID.randomUUID();
        // ERP says 89.20 (server 89.00 → 0.22 % < 0.5 %): accepted, the server price wins
        String body = """
                {"sellerCompanyId":"%s","externalRef":"ERP-1001","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10,"expectedUnitNet":"89.20"}]}
                """.formatted(FakeOfferCatalog.AGRO, FakeOfferCatalog.NPK);
        JsonNode r = call(system(buyer, body), 201);

        assertThat(r.path("outcome").asString()).isEqualTo("CREATED");
        assertThat(r.path("status").asString()).isEqualTo("SUBMITTED");
        assertThat(r.path("orderNumber").asString()).matches("ZAM/\\d{4}/\\d{2}/\\d{4}");
        assertThat(r.path("externalRef").asString()).isEqualTo("ERP-1001");
        assertThat(r.path("flags").size()).isZero();
        UUID orderId = UUID.fromString(r.path("id").asString());
        assertThat(r.path("orderId").asString()).isEqualTo(orderId.toString());

        assertThat(jdbc.queryForObject("SELECT source FROM orders.orders WHERE id=?", String.class, orderId))
                .isEqualTo("IMPORT");
        assertThat(jdbc.queryForObject("SELECT unit_price_net::text FROM orders.order_lines WHERE order_id=?",
                String.class, orderId)).isEqualTo("89.00");
        assertThat(sagaStep(orderId)).isEqualTo("RESERVING");
        assertThat(outbox(orderId)).containsExactly("order-events:OrderSubmitted", "inventory-commands:ReserveStock");
        assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id=? AND event_type='OrderSubmitted'",
                String.class, orderId)).contains("\"source\": \"IMPORT\"");

        // idempotent by (buyer, externalRef): same order, 200, nothing new in the outbox
        JsonNode again = call(system(buyer, body), 200);
        assertThat(again.path("outcome").asString()).isEqualTo("EXISTING");
        assertThat(again.path("id").asString()).isEqualTo(orderId.toString());
        assertThat(outbox(orderId)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE buyer_company_id=?", Long.class, buyer))
                .isEqualTo(1L);
    }

    @Test
    void integrationRowFormWithPriceMismatchBecomesDraftWithoutSaga() throws Exception {
        UUID buyer = UUID.randomUUID();
        // exactly what backend/integration HttpDomainGateway sends for a CSV row (Polish column names)
        String body = """
                {"externalId":"ZK/2026/77","source":"IMPORT",
                 "fields":{"nr":"ZK/2026/77","indeks":"%s","ilosc":"12","cena_netto":"60,00",
                           "lokalizacja":"loc-main","externalId":"ZK/2026/77"}}
                """.formatted(FakeOfferCatalog.PASZA);
        JsonNode r = call(system(buyer, body), 201);

        assertThat(r.path("status").asString()).isEqualTo("DRAFT");
        assertThat(r.path("flags").get(0).asString()).isEqualTo("PRICE_MISMATCH");
        UUID orderId = UUID.fromString(r.path("id").asString());
        // server price 64.50 × 12 = 774.00, not the ERP 60.00
        assertThat(jdbc.queryForObject("SELECT goods_net::text FROM orders.orders WHERE id=?", String.class, orderId))
                .isEqualTo("774.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_saga WHERE order_id=?", Long.class, orderId))
                .isZero();
        assertThat(outbox(orderId)).isEmpty();
    }

    // ------------------------------------------------------------------ T3: buyer submits a reviewed draft

    MockHttpServletRequestBuilder submit(UUID orderId, UUID tenant, String roles) {
        return post("/api/v1/orders/{id}/submit", orderId).header("X-User-Id", UUID.randomUUID().toString())
                .header("X-Tenant-Id", tenant.toString()).header("X-User-Roles", roles)
                .header("X-User-Email", "joanna@test").contentType(MediaType.APPLICATION_JSON);
    }

    UUID importDraft(UUID buyer, String ref) throws Exception {
        String body = """
                {"externalRef":"%s","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":12,"expectedUnitNet":"60.00"}]}
                """.formatted(ref, FakeOfferCatalog.PASZA);
        JsonNode r = call(system(buyer, body), 201);
        assertThat(r.path("status").asString()).isEqualTo("DRAFT");
        return UUID.fromString(r.path("id").asString());
    }

    @Test
    void buyerSubmitsReviewedDraftWhichIsRepricedAndStartsTheSaga() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID orderId = importDraft(buyer, "ERP-D1");
        // the buyer sees the review flag on the draft
        JsonNode draft = call(get("/api/v1/orders/{id}", orderId).header("X-User-Id", UUID.randomUUID().toString())
                .header("X-Tenant-Id", buyer.toString()).header("X-User-Roles", "PURCHASER"), 200);
        assertThat(draft.path("importFlags").get(0).asString()).isEqualTo("PRICE_MISMATCH");
        // stale draft prices must not survive the submit: server re-prices (64.50 × 12 = 774.00)
        jdbc.update("UPDATE orders.order_lines SET unit_price_net = 1.00, line_net = 12.00 WHERE order_id = ?", orderId);
        jdbc.update("UPDATE orders.orders SET goods_net = 12.00 WHERE id = ?", orderId);

        JsonNode r = call(submit(orderId, buyer, "PURCHASER"), 200);

        assertThat(r.path("status").asString()).isEqualTo("SUBMITTED");
        assertThat(r.path("riskReview").asBoolean()).isFalse();
        assertThat(r.has("importFlags")).isFalse();
        assertThat(r.path("goodsNet").asString()).isEqualTo("774.00");
        assertThat(r.path("lines").get(0).path("unitPrice").asString()).isEqualTo("64.50");
        assertThat(jdbc.queryForObject("SELECT import_flags FROM orders.orders WHERE id=?", String.class, orderId)).isNull();
        assertThat(orderStatus(orderId)).isEqualTo("SUBMITTED");
        assertThat(sagaStep(orderId)).isEqualTo("RESERVING");
        assertThat(outbox(orderId)).containsExactly("order-events:OrderStatusChanged", "order-events:OrderSubmitted",
                "inventory-commands:ReserveStock");
        assertThat(jdbc.queryForList("SELECT to_status FROM orders.order_status_history WHERE order_id=? ORDER BY changed_at",
                String.class, orderId)).containsExactlyInAnyOrder("DRAFT", "SUBMITTED");
    }

    @Test
    void submitIsTenantGuardedAndOnlyForDrafts() throws Exception {
        UUID buyer = UUID.randomUUID();
        UUID orderId = importDraft(buyer, "ERP-D2");
        // another company → 404 (IDOR), seller role → 403
        call(submit(orderId, UUID.randomUUID(), "PURCHASER"), 404);
        call(submit(orderId, buyer, "SALES_MANAGER"), 403);
        assertThat(orderStatus(orderId)).isEqualTo("DRAFT");

        call(submit(orderId, buyer, "COMPANY_ADMIN"), 200);
        // already SUBMITTED → 409, nothing new in the outbox
        int events = outbox(orderId).size();
        JsonNode again = call(submit(orderId, buyer, "PURCHASER"), 409);
        assertThat(again.path("code").asString()).isEqualTo("ORDER_INVALID_TRANSITION");
        assertThat(outbox(orderId)).hasSize(events);
    }

    @Test
    void requiresReviewFlagKeepsOrderInDraft() throws Exception {
        String body = """
                {"externalRef":"ERP-R1","deliveryLocationId":"loc-main","requiresReview":true,
                 "lines":[{"offerId":"%s","quantity":12}]}
                """.formatted(FakeOfferCatalog.FOLIA);
        JsonNode r = call(system(UUID.randomUUID(), body), 201);
        assertThat(r.path("status").asString()).isEqualTo("DRAFT");
        assertThat(r.path("flags").get(0).asString()).isEqualTo("REVIEW");
    }

    @Test
    void rejectsForeignCallersAndInvalidImports() throws Exception {
        UUID buyer = UUID.randomUUID();
        String ok = """
                {"externalRef":"ERP-X","deliveryLocationId":"loc-main","lines":[{"offerId":"%s","quantity":10}]}
                """.formatted(FakeOfferCatalog.NPK);
        // an end user cannot import, even with the header
        call(post("/api/v1/orders/imports").header("X-User-Id", UUID.randomUUID().toString())
                .header("X-Tenant-Id", buyer.toString()).header("X-User-Roles", "PURCHASER")
                .header("X-Acting-Company-Id", buyer.toString())
                .contentType(MediaType.APPLICATION_JSON).content(ok), 403);
        // system identity without an acting company → 401 (no tenant)
        call(system(null, ok), 401);
        // buyerCompanyId must be the acting company
        JsonNode mismatch = call(system(buyer, """
                {"buyerCompanyId":"%s","externalRef":"ERP-Y","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10}]}""".formatted(UUID.randomUUID(), FakeOfferCatalog.NPK)), 403);
        assertThat(mismatch.path("code").asString()).isEqualTo("ORDER_IMPORT_BUYER_MISMATCH");
        // one import = one seller
        JsonNode multi = call(system(buyer, """
                {"externalRef":"ERP-Z","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10},{"offerId":"%s","quantity":12}]}"""
                .formatted(FakeOfferCatalog.NPK, FakeOfferCatalog.FOLIA)), 422);
        assertThat(multi.path("code").asString()).isEqualTo("ORDER_IMPORT_MULTIPLE_SELLERS");
        // declared seller must own the offers
        JsonNode seller = call(system(buyer, """
                {"sellerCompanyId":"%s","externalRef":"ERP-S","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10}]}""".formatted(FakeOfferCatalog.MEGA, FakeOfferCatalog.NPK)), 422);
        assertThat(seller.path("code").asString()).isEqualTo("ORDER_IMPORT_SELLER_MISMATCH");
        // no external ref / unknown offer
        assertThat(call(system(buyer, "{\"lines\":[]}"), 422).path("code").asString()).isEqualTo("ORDER_IMPORT_INVALID");
        assertThat(call(system(buyer, """
                {"externalRef":"ERP-U","deliveryLocationId":"loc-main","lines":[{"offerId":"nope","quantity":1}]}"""), 422)
                .path("code").asString()).isEqualTo("CATALOG_OFFER_UNKNOWN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE buyer_company_id=?", Long.class, buyer))
                .isZero();
    }

    @Test
    void priceMismatchThreshold() {
        var offer = new FakeOfferCatalog().findOffers(List.of(FakeOfferCatalog.PASZA), null).get(FakeOfferCatalog.PASZA);
        var priced = List.of(new com.marianciuc.nexifly.orders.pricing.PricedLine(offer, 1,
                new java.math.BigDecimal("100.00"), "bazowa", null, null, null, null, null));
        assertThat(OrderImportService.priceMismatch(List.of(new OrderImportService.RequestedLine(
                FakeOfferCatalog.PASZA, 1, new java.math.BigDecimal("100.50"))), priced)).isFalse();
        assertThat(OrderImportService.priceMismatch(List.of(new OrderImportService.RequestedLine(
                FakeOfferCatalog.PASZA, 1, new java.math.BigDecimal("100.51"))), priced)).isTrue();
    }
}
