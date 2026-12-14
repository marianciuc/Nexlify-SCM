package com.marianciuc.nexifly.inventory.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * Seller pricing endpoints against the seeded DB. Mutating tests use a fresh random seller tenant with its own
 * offers (inserted directly), so the shared demo seed stays untouched.
 */
class SellerPricingIT extends IntegrationTestBase {

    private static final String FS23 = "30000000-0000-0000-0000-000000000001";
    private static final String FOIL_MASTER = "20000000-0000-0000-0000-000000000012";

    @Autowired
    JdbcTemplate jdbc;

    private static MockHttpServletRequestBuilder salesManager(MockHttpServletRequestBuilder b, UUID tenant) {
        return as(b, tenant, "SALES_MANAGER", "SELL");
    }

    private static MockHttpServletRequestBuilder owner(MockHttpServletRequestBuilder b, UUID tenant) {
        return as(b, tenant, "COMPANY_ADMIN", "SELL");
    }

    private UUID offer(UUID seller, String price, String cost, String source) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost,
                                    price_source, price_mode, tiers, created_at, updated_at)
                VALUES (?, ?::uuid, ?, ?, 'ACTIVE', ?::numeric, ?::numeric, ?, ?, '[]', now(), now())
                """, id, FOIL_MASTER, seller, "T-" + id.toString().substring(0, 8), price, cost, source,
                "MARKUP_RULE".equals(source) ? "rule" : "manual");
        return id;
    }

    private static JsonNode json(MvcResult r) throws Exception {
        return JsonText.mapper().readTree(r.getResponse().getContentAsString());
    }

    private long outbox(UUID aggregateId, String eventType) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = ?",
                Long.class, aggregateId, eventType);
        return n == null ? 0 : n;
    }

    // ---------------------------------------------------------------- offer detail

    @Test
    void offerDetailHasTheOfferDetailShape() throws Exception {
        JsonNode d = json(mvc.perform(seller(get("/api/v1/seller/offers/{id}", FS23)))
                .andExpect(status().isOk()).andReturn());
        assertThat(d.get("offer").get("id").asString()).isEqualTo(FS23);
        assertThat(d.get("offer").has("marginPct")).isTrue();
        assertThat(d.get("mode").asString()).isIn("manual", "rule");
        assertThat(d.has("override")).isTrue();
        assertThat(d.get("history").isArray()).isTrue();
        JsonNode h = d.get("history").get(0);
        assertThat(h.has("at") && h.has("netPrice") && h.has("source") && h.has("by") && h.has("event")).isTrue();
        JsonNode stock = d.get("stock");
        assertThat(stock.size()).isGreaterThanOrEqualTo(2);
        assertThat(stock.get(0).has("code") && stock.get(0).has("name") && stock.get(0).has("available")
                && stock.get(0).has("reserved")).isTrue();
        assertThat(d.get("leadTimeDays").isInt()).isTrue();
        JsonNode p = d.get("packaging");
        assertThat(p.get("unitsPerCarton").asInt()).isEqualTo(6);
        assertThat(p.get("cartonsPerPallet").asInt()).isEqualTo(40);
        assertThat(p.get("grossWeightKg").isString()).isTrue();
        assertThat(p.has("dimensionsMm")).isTrue();
        JsonNode channels = d.get("channels");
        assertThat(channels).anySatisfy(c -> assertThat(c.get("kind").asString()).isEqualTo("priceList"));
        assertThat(channels).anySatisfy(c -> {
            assertThat(c.get("kind").asString()).isEqualTo("contract");
            assertThat(c.get("minQty").asInt()).isEqualTo(400);
            assertThat(c.get("buyersCount").asInt()).isEqualTo(1);
        });
        assertThat(d.get("rule").get("scope").asString()).isEqualTo("product");
        assertThat(d.get("rule").get("target").asString()).isEqualTo(FS23);
        assertThat(d.get("rule").get("rounding").asString()).isEqualTo("0.10");
        assertThat(d.get("lowestChannel").get("netPrice").asString()).isEqualTo("16.50");
    }

    @Test
    void foreignOrUnknownOfferIs404() throws Exception {
        mvc.perform(seller(get("/api/v1/seller/offers/{id}", "30000000-0000-0000-0000-000000000002")))
                .andExpect(status().isNotFound());
        mvc.perform(seller(get("/api/v1/seller/offers/{id}", "nope"))).andExpect(status().isNotFound());
        mvc.perform(buyer(get("/api/v1/seller/offers/{id}", FS23))).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- price + margin protection

    @Test
    void marginBelowFivePercentIsBlockedUntilOwnerOverride() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID offerId = offer(tenant, "21.50", "13.90", "MANUAL");

        MvcResult blocked = mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/price", offerId), tenant)
                        .content("{\"mode\":\"manual\",\"netPrice\":\"14.00\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"))
                .andReturn();
        JsonNode violations = JsonText.mapper().readTree(json(blocked).get("detail").asString());
        assertThat(violations.isArray()).isTrue();
        assertThat(violations.get(0).get("offerId").asString()).isEqualTo(offerId.toString());
        assertThat(violations.get(0).get("marginPct").asDouble()).isEqualTo(0.7);
        assertThat(violations.get(0).get("minPrice").asString()).isEqualTo("14.64");
        assertThat(violations.get(0).has("productName")).isTrue();

        // 5–10 % is only a warning.
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/price", offerId), tenant)
                        .content("{\"mode\":\"manual\",\"netPrice\":\"15.00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPrice").value("15.00"))
                .andExpect(jsonPath("$.marginPct").value(7.3))
                .andExpect(jsonPath("$.priceSource").value("MANUAL"))
                .andExpect(jsonPath("$.tiers[0].unitPrice").value("15.00"));

        String override = "{\"netPrice\":\"14.00\",\"reason\":\"CLEARANCE\",\"validUntil\":\"2099-12-31\",\"comment\":\"Wyprzedaż\"}";
        mvc.perform(salesManager(post("/api/v1/seller/offers/{id}/margin-override", offerId), tenant).content(override))
                .andExpect(status().isForbidden());
        mvc.perform(owner(post("/api/v1/seller/offers/{id}/margin-override", offerId), tenant).content(override))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPrice").value("14.00"));

        // The approved exception now covers 14.00 (and above), not below.
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/price", offerId), tenant)
                        .content("{\"mode\":\"manual\",\"netPrice\":\"14.00\"}"))
                .andExpect(status().isOk());
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/price", offerId), tenant)
                        .content("{\"mode\":\"manual\",\"netPrice\":\"13.95\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));

        JsonNode d = json(mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", offerId), tenant))
                .andExpect(status().isOk()).andReturn());
        assertThat(d.get("override").get("reason").asString()).isEqualTo("CLEARANCE");
        assertThat(d.get("override").get("netPrice").asString()).isEqualTo("14.00");
        assertThat(d.get("override").get("approvedBy").asString()).isEqualTo(USER.toString());
        assertThat(d.get("override").has("approvedAt")).isTrue();
        assertThat(d.get("history").get(0).get("event").asString()).isEqualTo("manual");
        assertThat(d.get("history")).anySatisfy(e -> assertThat(e.get("event").asString()).isEqualTo("override"));
        assertThat(d.get("stock").isArray()).isTrue();
        assertThat(d.get("rule").isNull()).isTrue();
        assertThat(d.get("lowestChannel").isNull()).isTrue();
        assertThat(outbox(offerId, "OfferUpserted")).isGreaterThanOrEqualTo(3);
        assertThat(outbox(offerId, "OfferMarginOverridden")).isEqualTo(1);
    }

    @Test
    void overrideBelowCostNeedsExpiringBatchReason() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID offerId = offer(tenant, "21.50", "13.90", "MANUAL");
        mvc.perform(owner(post("/api/v1/seller/offers/{id}/margin-override", offerId), tenant)
                        .content("{\"netPrice\":\"12.00\",\"reason\":\"STRATEGIC\",\"validUntil\":\"2099-01-01\",\"comment\":\"\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_OVERRIDE_BELOW_COST"));
        mvc.perform(owner(post("/api/v1/seller/offers/{id}/margin-override", offerId), tenant)
                        .content("{\"netPrice\":\"12.00\",\"reason\":\"EXPIRING_BATCH\",\"validUntil\":\"2099-01-01\",\"comment\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.marginPct").value(-15.8));
    }

    @Test
    void ruleModeComputesThePriceServerSide() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID offerId = offer(tenant, "30.00", "14.80", "MANUAL");
        mvc.perform(salesManager(post("/api/v1/seller/markup-rules"), tenant)
                        .content("{\"scope\":\"all\",\"target\":null,\"markupPct\":25,\"minMarginPct\":5,\"rounding\":\"0.05\",\"exampleCost\":\"14.80\"}"))
                .andExpect(status().isOk());
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/price", offerId), tenant)
                        .content("{\"mode\":\"rule\",\"netPrice\":\"1.00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPrice").value("18.50"))
                .andExpect(jsonPath("$.priceSource").value("MARKUP_RULE"));
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", offerId), tenant))
                .andExpect(jsonPath("$.mode").value("rule"))
                .andExpect(jsonPath("$.history[0].event").value("rule"))
                .andExpect(jsonPath("$.history[0].source").value("MARKUP_RULE"));
    }

    // ---------------------------------------------------------------- tiers + packaging

    @Test
    void tiersMustBeMonotonicAndRespectTheMargin() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID offerId = offer(tenant, "24.90", "14.80", "MANUAL");
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/tiers", offerId), tenant)
                        .content("{\"tiers\":[{\"minQty\":1,\"unitPrice\":\"24.90\"},{\"minQty\":50,\"unitPrice\":\"25.00\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TIERS_NOT_MONOTONIC"));
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/tiers", offerId), tenant)
                        .content("{\"tiers\":[{\"minQty\":1,\"unitPrice\":\"24.90\"},{\"minQty\":400,\"unitPrice\":\"15.00\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/tiers", offerId), tenant)
                        .content("{\"tiers\":[{\"minQty\":1,\"unitPrice\":\"26,00\"},{\"minQty\":50,\"unitPrice\":\"23.4\"},{\"minQty\":400,\"unitPrice\":\"17.20\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.netPrice").value("26.00"))
                .andExpect(jsonPath("$.tiers.length()").value(3))
                .andExpect(jsonPath("$.tiers[1].unitPrice").value("23.40"))
                .andExpect(jsonPath("$.tiers[2].minQty").value(400));
    }

    @Test
    void packagingIsValidatedAndPublishesTheLogisticsProfile() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID offerId = offer(tenant, "24.90", "14.80", "MANUAL");
        String pack = "\"packaging\":{\"unitsPerCarton\":6,\"cartonsPerPallet\":40,\"grossWeightKg\":\"2.45\",\"dimensionsMm\":\"500 × 100 × 100\"}";
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/packaging", offerId), tenant)
                        .content("{\"moq\":10,\"multiple\":3," + pack + "}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PACKAGING_INVALID"));
        // MOQ / multiple stay on the offer: no packaging in the body is fine
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/packaging", offerId), tenant)
                        .content("{\"moq\":12,\"multiple\":6}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moq").value(12))
                .andExpect(jsonPath("$.multiple").value(6));
        assertThat(outbox(offerId, "ProductLogisticsProfileChanged")).isEqualTo(1);
        // OfferUpserted carries the MOQ in every shape (rfq checks I11 "not less than the offer MOQ" with it)
        String upserted = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'OfferUpserted' ORDER BY seq DESC LIMIT 1", String.class, offerId);
        JsonNode event = JsonText.mapper().readTree(upserted);
        JsonNode body = event.has("payload") ? event.path("payload") : event;
        assertThat(body.path("moq").asInt()).isEqualTo(12);
        // … and the order multiple (rfq checks I5 "the offer multiple is respected" at bid submission)
        assertThat(body.path("orderMultiple").asInt()).isEqualTo(6);
        // vault 33 §3: the packaging belongs to the (ACTIVE, already profiled) master product → not the seller's call
        mvc.perform(salesManager(put("/api/v1/seller/offers/{id}/packaging", offerId), tenant)
                        .content("{\"moq\":12,\"multiple\":6," + pack + "}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PACKAGING_MASTER_LOCKED"));
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", offerId), tenant))
                .andExpect(jsonPath("$.packagingEditable").value(false))
                .andExpect(jsonPath("$.packaging.unitsPerCarton").value(
                        jdbc.queryForObject("SELECT units_per_level FROM product_packaging WHERE master_product_id = ?::uuid AND level = 'CARTON'",
                                Integer.class, FOIL_MASTER)));
    }

    // ---------------------------------------------------------------- markup rules + reprice

    @Test
    void repriceUpdatesRulePricedOffersAndReturnsTheCount() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID ruled = offer(tenant, "10.00", "14.80", "MARKUP_RULE");
        UUID manual = offer(tenant, "10.00", "14.80", "MANUAL");
        mvc.perform(salesManager(post("/api/v1/seller/markup-rules"), tenant)
                        .content("{\"scope\":\"all\",\"markupPct\":25,\"minMarginPct\":4,\"rounding\":\"0.05\",\"exampleCost\":\"14.80\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));
        JsonNode rule = json(mvc.perform(salesManager(post("/api/v1/seller/markup-rules"), tenant)
                        .content("{\"scope\":\"all\",\"target\":null,\"markupPct\":25,\"minMarginPct\":5,\"rounding\":\"0.05\",\"exampleCost\":\"14.80\"}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(rule.get("id").asString()).isNotBlank();
        assertThat(rule.get("markupPct").asDouble()).isEqualTo(25.0);
        assertThat(rule.get("exampleCost").asString()).isEqualTo("14.80");
        assertThat(rule.get("target").isNull()).isTrue();

        String count = mvc.perform(salesManager(post("/api/v1/seller/markup-rules:reprice"), tenant))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(count.trim()).isEqualTo("1");
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", ruled), tenant))
                .andExpect(jsonPath("$.offer.netPrice").value("18.50"))
                .andExpect(jsonPath("$.rule.id").value(rule.get("id").asString()));
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", manual), tenant))
                .andExpect(jsonPath("$.offer.netPrice").value("10.00"));

        // Raising the minimum margin clamps the price to minPriceFor(cost, min).
        mvc.perform(salesManager(put("/api/v1/seller/markup-rules/{id}", rule.get("id").asString()), tenant)
                        .content("{\"id\":\"" + rule.get("id").asString() + "\",\"scope\":\"all\",\"target\":null,\"markupPct\":5,\"minMarginPct\":8,\"rounding\":\"0.05\",\"exampleCost\":\"14.80\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minMarginPct").value(8.0));
        mvc.perform(salesManager(post("/api/v1/seller/markup-rules:reprice"), tenant)).andExpect(status().isOk());
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", ruled), tenant))
                .andExpect(jsonPath("$.offer.netPrice").value("16.09"));
        mvc.perform(salesManager(get("/api/v1/seller/markup-rules"), tenant))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void seededRulesListsAndContractsAreVisibleToTheSeller() throws Exception {
        mvc.perform(seller(get("/api/v1/seller/markup-rules")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.scope == 'all')].markupPct").value(25.0))
                .andExpect(jsonPath("$[?(@.scope == 'category')].target").value("Chemia"));
        mvc.perform(seller(get("/api/v1/seller/price-lists")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'Hurt Pomorze')].draft").value(false))
                .andExpect(jsonPath("$[?(@.name == 'Q1 2027 (szkic)')].validTo").value(org.hamcrest.Matchers.contains((Object) null)));
        mvc.perform(seller(get("/api/v1/seller/contracts")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.number == 'UM/2026/0012')].buyer").value("Hurtownia Bałtyk sp. z o.o."));
        mvc.perform(seller(get("/api/v1/seller/contracts/{id}", "62000000-0000-0000-0000-000000000001")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.history[0].event").value("lineAdded"))
                .andExpect(jsonPath("$.history[1].subject").doesNotExist());
        mvc.perform(as(get("/api/v1/seller/contracts/{id}", "62000000-0000-0000-0000-000000000001"), MEGA,
                "SALES_MANAGER", "SELL")).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- price lists

    @Test
    void priceListLinesAreMarginChecked() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID a = offer(tenant, "24.90", "14.80", "MANUAL");
        UUID b = offer(tenant, "2.95", "1.97", "MANUAL");
        MvcResult bad = mvc.perform(salesManager(post("/api/v1/seller/price-lists"), tenant)
                        .content("{\"name\":\"Hurt\",\"buyers\":[],\"validFrom\":\"2026-01-01\",\"validTo\":null,\"draft\":false,"
                                + "\"items\":[{\"offerId\":\"" + a + "\",\"netPrice\":\"20.00\"},{\"offerId\":\"" + b + "\",\"netPrice\":\"2.00\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"))
                .andReturn();
        JsonNode violations = JsonText.mapper().readTree(json(bad).get("detail").asString());
        assertThat(violations.size()).isEqualTo(1);
        assertThat(violations.get(0).get("offerId").asString()).isEqualTo(b.toString());
        assertThat(violations.get(0).get("minPrice").asString()).isEqualTo("2.08");

        JsonNode list = json(mvc.perform(salesManager(post("/api/v1/seller/price-lists"), tenant)
                        .content("{\"name\":\"Hurt\",\"buyers\":[\"Hurtownia Bałtyk sp. z o.o.\"],\"validFrom\":\"2026-01-01\",\"validTo\":\"2099-01-31\",\"draft\":false,"
                                + "\"items\":[{\"offerId\":\"" + a + "\",\"netPrice\":\"20.00\"},{\"offerId\":\"" + b + "\",\"netPrice\":\"2.10\"}]}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(list.get("id").asString()).isNotBlank();
        assertThat(list.get("buyers").get(0).asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(list.get("validTo").asString()).isEqualTo("2099-01-31");
        assertThat(list.get("items").get(1).get("netPrice").asString()).isEqualTo("2.10");

        String id = list.get("id").asString();
        mvc.perform(salesManager(put("/api/v1/seller/price-lists/{id}", id), tenant)
                        .content("{\"id\":\"" + id + "\",\"name\":\"Hurt 2\",\"buyers\":[],\"validFrom\":\"2026-01-01\",\"validTo\":null,\"draft\":true,"
                                + "\"items\":[{\"offerId\":\"" + a + "\",\"netPrice\":\"19.90\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Hurt 2"))
                .andExpect(jsonPath("$.draft").value(true))
                .andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(salesManager(get("/api/v1/seller/price-lists"), tenant))
                .andExpect(jsonPath("$.length()").value(1));
        // Active list switched the manual offers to the "Cennik" source.
        mvc.perform(salesManager(get("/api/v1/seller/offers/{id}", b), tenant))
                .andExpect(jsonPath("$.offer.priceSource").value("PRICE_LIST"));
        mvc.perform(seller(put("/api/v1/seller/price-lists/{id}", id))
                        .content("{\"name\":\"x\",\"validFrom\":\"2026-01-01\",\"items\":[]}"))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- contracts + buyer agreements

    @Test
    void contractLifecycleAndBuyerView() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID a = offer(tenant, "24.90", "14.80", "MANUAL");
        UUID b = offer(tenant, "38.50", "24.60", "MANUAL");
        mvc.perform(salesManager(post("/api/v1/seller/contracts"), tenant)
                        .content("{\"buyer\":\"Hurtownia Bałtyk\",\"offerId\":\"" + a + "\",\"netPrice\":\"15.00\",\"minQty\":400,\"validFrom\":\"2026-01-01\",\"validTo\":\"2099-03-31\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MARGIN_BELOW_MIN"));
        JsonNode c = json(mvc.perform(salesManager(post("/api/v1/seller/contracts"), tenant)
                        .content("{\"buyer\":\"Hurtownia Bałtyk\",\"offerId\":\"" + a + "\",\"netPrice\":\"16.50\",\"minQty\":400,\"validFrom\":\"2026-01-01\",\"validTo\":\"2099-03-31\"}"))
                .andExpect(status().isOk()).andReturn());
        String id = c.get("id").asString();
        assertThat(c.get("number").asString()).matches("UM/\\d{4}/\\d{2}/\\d{4}");
        assertThat(c.get("buyer").asString()).isEqualTo("Hurtownia Bałtyk sp. z o.o.");
        assertThat(c.get("lines").get(0).get("netPrice").asString()).isEqualTo("16.50");
        assertThat(c.get("ended").asBoolean()).isFalse();
        assertThat(c.get("history").get(0).get("event").asString()).isEqualTo("created");
        assertThat(c.get("history").get(0).has("subject")).isFalse();

        mvc.perform(salesManager(put("/api/v1/seller/contracts/{id}", id), tenant)
                        .content("{\"id\":\"" + id + "\",\"buyer\":\"Hurtownia Bałtyk\",\"offerId\":\"" + b + "\",\"netPrice\":\"36.90\",\"minQty\":120,\"validFrom\":\"2026-01-01\",\"validTo\":\"2099-03-31\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.history[0].event").value("lineAdded"));

        JsonNode agreements = json(mvc.perform(buyer(get("/api/v1/pricing/agreements").param("role", "buyer")))
                .andExpect(status().isOk()).andReturn());
        JsonNode mine = null;
        for (JsonNode ag : agreements) {
            if (ag.get("id").asString().equals(id + ":" + b)) {
                mine = ag;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("number").asString()).isEqualTo(c.get("number").asString());
        assertThat(mine.get("price").asString()).isEqualTo("36.90");
        assertThat(mine.get("catalogPrice").asString()).isEqualTo("38.50");
        assertThat(mine.get("minQuantity").asInt()).isEqualTo(120);
        assertThat(mine.get("masterProductId").asString()).isEqualTo(FOIL_MASTER);
        assertThat(mine.get("status").asString()).isEqualTo("ACTIVE");
        for (String key : new String[] {"sellerName", "productName", "unit", "validFrom", "validTo", "signedBy", "terms"}) {
            assertThat(mine.has(key)).as(key).isTrue();
        }

        mvc.perform(salesManager(post("/api/v1/seller/contracts/{id}/end", id), tenant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ended").value(true))
                .andExpect(jsonPath("$.history[0].event").value("ended"));
        mvc.perform(salesManager(put("/api/v1/seller/contracts/{id}", id), tenant)
                        .content("{\"id\":\"" + id + "\",\"buyer\":\"x\",\"offerId\":\"" + b + "\",\"netPrice\":\"36.90\",\"minQty\":120,\"validFrom\":\"2026-01-01\",\"validTo\":\"2099-03-31\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTRACT_ENDED"));
        assertThat(outbox(UUID.fromString(id), "PriceContractEnded")).isEqualTo(1);
    }

    @Test
    void buyerSeesSeededAgreements() throws Exception {
        JsonNode agreements = json(mvc.perform(buyer(get("/api/v1/pricing/agreements").param("role", "buyer")))
                .andExpect(status().isOk()).andReturn());
        JsonNode fs23 = null;
        JsonNode expiring = null;
        for (JsonNode ag : agreements) {
            if (ag.get("id").asString().equals("62000000-0000-0000-0000-000000000001:" + FS23)) {
                fs23 = ag;
            }
            if (ag.get("number").asString().equals("UM/2026/0009")) {
                expiring = ag;
            }
        }
        assertThat(fs23).isNotNull();
        assertThat(fs23.get("sellerName").asString()).isEqualTo("Agro-Pol S.A.");
        assertThat(fs23.get("productName").asString()).startsWith("Folia stretch 23");
        assertThat(fs23.get("price").asString()).isEqualTo("16.50");
        assertThat(fs23.get("minQuantity").asInt()).isEqualTo(400);
        assertThat(fs23.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(fs23.get("signedBy").asString()).contains("Anna Zielińska");
        assertThat(expiring).isNotNull();
        assertThat(expiring.get("status").asString()).isEqualTo("EXPIRING");
        // Mega-Trade has no contracts as a buyer.
        mvc.perform(as(get("/api/v1/pricing/agreements").param("role", "buyer"), MEGA, "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }
}
