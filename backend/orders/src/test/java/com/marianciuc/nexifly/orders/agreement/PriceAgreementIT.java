package com.marianciuc.nexifly.orders.agreement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * {@code POST/GET /api/v1/orders/price-agreements} (vault 24 §5.3 PRICE, note 08 §7 / I2): integration upsert as
 * {@code SYSTEM_INTERNAL} + acting seller, period rules, and the agreement price applied to the next order.
 * Clock: {@link IntegrationTest#START} = 2026-11-20.
 */
@AutoConfigureMockMvc
class PriceAgreementIT extends IntegrationTest {

    static final String PATH = "/api/v1/orders/price-agreements";

    @Autowired
    MockMvc mvc;

    MockHttpServletRequestBuilder upsert(UUID actingSeller, String body) {
        MockHttpServletRequestBuilder b = post(PATH).header("Authorization", TestJwts.system())
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (actingSeller != null) b.header("X-Acting-Company-Id", actingSeller.toString());
        return b;
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expected) throws Exception {
        String body = mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    static String row(UUID buyer, String offer, String price, String from, String to) {
        return """
                {"buyerCompanyId":"%s","offerId":"%s","agreedPriceNet":"%s","minQty":10,"validFrom":"%s",
                 "validTo":%s,"externalRef":"KONTR-7|NPK-25"}
                """.formatted(buyer, offer, price, from, to == null ? "null" : "\"" + to + "\"");
    }

    @Test
    void upsertIsIdempotentByNaturalKeyAndTheNextOrderUsesTheAgreementPrice() throws Exception {
        UUID buyer = UUID.randomUUID();
        JsonNode created = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "84.5", "2026-11-01",
                null)), 201);
        assertThat(created.path("outcome").asString()).isEqualTo("CREATED");
        JsonNode a = created.path("agreement");
        assertThat(a.path("sellerCompanyId").asString()).isEqualTo(FakeOfferCatalog.AGRO.toString());
        assertThat(a.path("agreedPriceNet").asString()).isEqualTo("84.50");
        assertThat(a.path("active").asBoolean()).isTrue();
        assertThat(a.path("externalRef").asString()).isEqualTo("KONTR-7|NPK-25");
        String id = a.path("id").asString();

        JsonNode again = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "84.50", "2026-11-01",
                null)), 200);
        assertThat(again.path("outcome").asString()).isEqualTo("UNCHANGED");
        JsonNode changed = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "83.90", "2026-11-01",
                null)), 200);
        assertThat(changed.path("outcome").asString()).isEqualTo("UPDATED");
        assertThat(changed.path("agreement").path("id").asString()).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.price_agreements WHERE buyer_company_id=?",
                Long.class, buyer)).isEqualTo(1L);

        // the server price of the next order (import → PricingService) is the agreement, list price is 89.00
        String order = """
                {"externalRef":"ERP-PA-1","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":10}]}""".formatted(FakeOfferCatalog.NPK);
        JsonNode r = call(post("/api/v1/orders/imports").header("Authorization", TestJwts.system())
                .header("X-Acting-Company-Id", buyer.toString())
                .contentType(MediaType.APPLICATION_JSON).content(order), 201);
        UUID orderId = UUID.fromString(r.path("id").asString());
        assertThat(jdbc.queryForObject("SELECT unit_price_net::text FROM orders.order_lines WHERE order_id=?",
                String.class, orderId)).isEqualTo("83.90");
    }

    @Test
    void newPriceListSupersedesTheEarlierPeriodButALaterOverlapIsAConflict() throws Exception {
        UUID buyer = UUID.randomUUID();
        call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "86.00", "2026-01-01", null)), 201);
        JsonNode next = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "84.00", "2026-12-01",
                null)), 201);
        assertThat(next.path("superseded").get(0).path("validTo").asString()).isEqualTo("2026-11-30");
        assertThat(next.path("agreement").path("active").asBoolean()).isFalse();

        // a period starting before 2026-12-01 and running into it is ambiguous
        JsonNode conflict = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "85.00",
                "2026-06-01", "2026-12-15")), 409);
        assertThat(conflict.path("code").asString()).isEqualTo("PRICE_AGREEMENT_OVERLAP");
        // ending before the later period is fine: it supersedes the 2026-01-01 one from June
        JsonNode june = call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "85.00", "2026-06-01",
                "2026-11-30")), 201);
        assertThat(june.path("superseded").get(0).path("validTo").asString()).isEqualTo("2026-05-31");

        JsonNode list = call(get(PATH).header("Authorization",
                TestJwts.bearer(UUID.randomUUID().toString(), buyer.toString(), "PURCHASER", "BUY")), 200);
        assertThat(list).hasSize(3);
        assertThat(list.get(0).path("validFrom").asString()).isEqualTo("2026-12-01");
        assertThat(list.get(1).path("active").asBoolean()).isTrue();
        assertThat(list.get(1).path("agreedPriceNet").asString()).isEqualTo("85.00");
    }

    @Test
    void onlyTheSystemIdentityActingForTheOffersSellerMayWrite() throws Exception {
        UUID buyer = UUID.randomUUID();
        String ok = row(buyer, FakeOfferCatalog.NPK, "84.50", "2026-11-01", null);
        // end users (even the seller's sales manager) are not the import channel
        call(post(PATH).header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(),
                FakeOfferCatalog.AGRO.toString(), "SALES_MANAGER", "SELL")).contentType(MediaType.APPLICATION_JSON)
                .content(ok), 403);
        call(upsert(null, ok), 401);
        // the offer belongs to Agro-Pol, not to Mega-Trade
        assertThat(call(upsert(FakeOfferCatalog.MEGA, ok), 422).path("code").asString())
                .isEqualTo("PRICE_AGREEMENT_SELLER_MISMATCH");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, ok.replace("\"offerId\":\"" + FakeOfferCatalog.NPK,
                "\"sellerCompanyId\":\"" + FakeOfferCatalog.MEGA + "\",\"offerId\":\"" + FakeOfferCatalog.NPK)), 422)
                .path("code").asString()).isEqualTo("PRICE_AGREEMENT_SELLER_MISMATCH");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, row(buyer, "offer-nope", "1.00", "2026-11-01", null)), 422)
                .path("code").asString()).isEqualTo("CATALOG_OFFER_UNKNOWN");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "-1", "2026-11-01", null)),
                422).path("code").asString()).isEqualTo("PRICE_AGREEMENT_INVALID");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "1.005", "2026-11-01", null)),
                422).path("code").asString()).isEqualTo("PRICE_AGREEMENT_INVALID");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, row(buyer, FakeOfferCatalog.NPK, "1.00", "2026-11-01",
                "2026-10-01")), 422).path("code").asString()).isEqualTo("PRICE_AGREEMENT_INVALID");
        assertThat(call(upsert(FakeOfferCatalog.AGRO, row(FakeOfferCatalog.AGRO, FakeOfferCatalog.NPK, "1.00",
                "2026-11-01", null)), 422).path("code").asString()).isEqualTo("ORDER_SELF_PURCHASE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.price_agreements WHERE buyer_company_id=?",
                Long.class, buyer)).isZero();

        // without validFrom the agreement starts today; an unrelated company sees nothing
        JsonNode today = call(upsert(FakeOfferCatalog.AGRO, """
                {"buyerCompanyId":"%s","offerId":"%s","priceNet":"80.00"}""".formatted(buyer,
                FakeOfferCatalog.PASZA)), 201);
        assertThat(today.path("agreement").path("validFrom").asString()).isEqualTo("2026-11-20");
        assertThat(today.path("agreement").path("minQty").asInt()).isEqualTo(1);
        assertThat(call(get(PATH).header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), "PURCHASER", "BUY")), 200)).isEmpty();
        JsonNode seller = call(get(PATH).param("offerId", FakeOfferCatalog.PASZA).header("Authorization",
                TestJwts.system()).header("X-Acting-Company-Id", FakeOfferCatalog.AGRO.toString()), 200);
        assertThat(seller).anySatisfy(n -> assertThat(n.path("buyerCompanyId").asString()).isEqualTo(buyer.toString()));
        assertThat(seller).allSatisfy(n -> assertThat(n.path("offerId").asString()).isEqualTo(FakeOfferCatalog.PASZA));
        call(get(PATH).header("Authorization", TestJwts.system()), 401);
    }
}
