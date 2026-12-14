package com.marianciuc.nexifly.logistic.selfdelivery;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.ops.QuoteService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** WS-6 §5.12 on PostgreSQL: the settings endpoints, the audit and the quote's choice of carrier. */
@AutoConfigureMockMvc
class SelfDeliveryIT extends LogisticIntegrationTestBase {

    static final String URL = "/api/v1/logistics/self-delivery";

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    DepotRepository depots;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    DriverRepository drivers;
    @Autowired
    QuoteService quoteService;
    @Autowired
    Json json;

    /** A partner with TRANSPORT and a Kraków warehouse; the fleet parts are optional. */
    record Partner(UUID company, String token, UUID warehouse) {
    }

    Partner partner(boolean depot, boolean vehicle, boolean driver) {
        UUID company = UUID.randomUUID();
        String tag = suffix();
        entitlements.apply(new EntitlementsPayload(company, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        UUID warehouse = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng)
                VALUES (?, ?, 'KRK1', 'Mega-Trade', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167)""", warehouse, company);
        tx.executeWithoutResult(st -> {
            if (depot) {
                DepotEn d = new DepotEn();
                d.setId(UUID.randomUUID());
                d.setCarrierCompanyId(company);
                d.setCode("KRK");
                d.setName("Baza Kraków");
                d.setAddress("ul. Półłanki 18, Kraków");
                d.setLat(50.0275);
                d.setLng(20.0167);
                depots.save(d);
            }
            if (vehicle) {
                VehicleEn v = new VehicleEn();
                v.setId(UUID.randomUUID());
                v.setCarrierCompanyId(company);
                v.setPlate("KR " + tag);
                v.setSlug(VehicleEn.slugOf(v.getPlate()));
                v.setTypeCode("VAN_3_5T");
                v.setDescription("Bus");
                v.setDepotCode("KRK");
                vehicles.save(v);
            }
            if (driver) {
                DriverEn d = new DriverEn();
                d.setId(UUID.randomUUID());
                d.setCarrierCompanyId(company);
                d.setSlug("drv-" + tag.toLowerCase());
                d.setName("Kierowca " + tag);
                d.setPhone("600000000");
                d.setEmail("drv-" + tag.toLowerCase() + "@nexlify.test");
                d.setDepotCode("KRK");
                d.setStatus(DriverStatus.ACTIVE);
                drivers.save(d);
            }
        });
        return new Partner(company, TestJwts.bearer(UUID.randomUUID().toString(), company.toString(), "FLEET_MANAGER", "CARRY,SELL"),
                warehouse);
    }

    record Answer(int status, String body, JsonNode tree) {
    }

    Answer call(String method, String token, String body) throws Exception {
        var request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), URL)
                .header("Authorization", token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
        String text = r.getContentAsString(UTF_8);
        return new Answer(r.getStatus(), text, json.tree(text.isBlank() ? "{}" : text));
    }

    static final String ENABLE = "{\"enabled\":true,\"depotCode\":\"KRK\",\"radiusKm\":50,\"basePriceNet\":\"60.00\","
            + "\"pricePerKmNet\":\"2.20\",\"leadDays\":1}";

    void ensurePlatformDepot() {
        if (depots.findByCarrierCompanyIdAndCode(CARRIER, "SZZ").isEmpty()) {
            DepotEn d = new DepotEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(CARRIER);
            d.setCode("SZZ");
            d.setName("SZZ · Szczecin");
            d.setAddress("ul. Portowa 1, 70-001 Szczecin");
            d.setLat(53.43);
            d.setLng(14.55);
            depots.save(d);
        }
    }

    JsonNode quote(Partner p, Boolean allow) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("sellerCompanyId", p.company().toString());
        req.put("buyerCompanyId", UUID.randomUUID().toString());
        req.put("pickupWarehouseId", p.warehouse().toString());
        req.put("dropOff", Map.of("lat", 50.0700, "lon", 19.9600));
        req.put("totalWeightKg", 400);
        if (allow != null) {
            req.put("allowSellerCarrier", allow);
        }
        return json.tree(json.write(quoteService.quote(json.tree(json.write(req)))));
    }

    // ------------------------------------------------------------------------------------------- quote

    @Test
    void quoteWithoutAllowFlagIsPlatform() throws Exception {
        ensurePlatformDepot();
        Partner p = partner(true, true, true);
        assertThat(call("PUT", p.token(), ENABLE).status()).isEqualTo(200);

        for (Boolean allow : new Boolean[]{null, false}) {
            JsonNode r = quote(p, allow);
            assertThat(r.path("carrier").path("mode").asString()).isEqualTo("PLATFORM");
            assertThat(r.path("carrier").has("companyId")).isFalse();
            UUID id = UUID.fromString(r.path("quoteId").asString());
            assertThat(jdbc.queryForMap("SELECT carrier_company_id, delivery_mode FROM delivery_quotes WHERE id = ?", id))
                    .containsEntry("carrier_company_id", CARRIER).containsEntry("delivery_mode", "PLATFORM");
        }
    }

    @Test
    void quoteStoresCarrierAndMode() throws Exception {
        Partner p = partner(true, true, true);
        assertThat(call("PUT", p.token(), ENABLE).status()).isEqualTo(200);

        JsonNode r = quote(p, true);

        assertThat(r.path("carrier").path("mode").asString()).isEqualTo("SELLER");
        assertThat(r.path("carrier").path("companyId").asString()).isEqualTo(p.company().toString());
        assertThat(r.path("carrier").path("name").asString()).isEqualTo("Mega-Trade");
        BigDecimal km = new BigDecimal(r.path("km").asString());
        BigDecimal expected = new BigDecimal("60.00").add(new BigDecimal("2.20").multiply(km.setScale(3, java.math.RoundingMode.HALF_UP)))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        assertThat(new BigDecimal(r.path("priceNet").path("amount").asString())).isEqualByComparingTo(expected);
        UUID id = UUID.fromString(r.path("quoteId").asString());
        assertThat(jdbc.queryForMap("SELECT carrier_company_id, delivery_mode, seller_company_id, depot_code FROM delivery_quotes WHERE id = ?", id))
                .containsEntry("carrier_company_id", p.company()).containsEntry("delivery_mode", "SELLER")
                .containsEntry("seller_company_id", p.company()).containsEntry("depot_code", "KRK");

        // Disabled again: the same request goes to the platform fleet.
        assertThat(call("PUT", p.token(), "{\"enabled\":false}").status()).isEqualTo(200);
        ensurePlatformDepot();
        assertThat(quote(p, true).path("carrier").path("mode").asString()).isEqualTo("PLATFORM");
    }

    // ------------------------------------------------------------------------------------------- settings

    @Test
    void emptySettingsAreReadWithDefaults() throws Exception {
        Partner p = partner(false, false, false);

        Answer a = call("GET", p.token(), null);

        assertThat(a.status()).isEqualTo(200);
        assertThat(a.tree().path("enabled").asBoolean()).isFalse();
        assertThat(a.tree().path("radiusKm").asInt()).isEqualTo(50);
        assertThat(a.tree().path("leadDays").asInt()).isEqualTo(1);
        assertThat(a.tree().path("version").asLong()).isZero();
    }

    @Test
    void enableWithoutDriverIs422() throws Exception {
        Partner p = partner(true, true, false);

        Answer a = call("PUT", p.token(), ENABLE);

        assertThat(a.status()).isEqualTo(422);
        assertThat(a.tree().path("code").asString()).isEqualTo("SELF_DELIVERY_NOT_READY");
        assertThat(a.tree().path("missing").valueStream().map(JsonNode::asString)).containsExactly("DRIVER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM self_delivery_settings WHERE carrier_company_id = ?", Long.class,
                p.company())).isZero();
    }

    @Test
    void enableWithNothingListsEveryMissingPart() throws Exception {
        Partner p = partner(false, false, false);

        Answer a = call("PUT", p.token(), "{\"enabled\":true}");

        assertThat(a.status()).isEqualTo(422);
        assertThat(a.tree().path("missing").valueStream().map(JsonNode::asString)).containsExactly("DEPOT", "VEHICLE", "DRIVER");
    }

    @Test
    void boundsAre400() throws Exception {
        Partner p = partner(true, true, true);
        for (String bad : List.of("{\"radiusKm\":4}", "{\"radiusKm\":301}", "{\"leadDays\":-1}", "{\"leadDays\":15}",
                "{\"basePriceNet\":\"-1.00\"}", "{\"pricePerKmNet\":\"-0.01\"}", "{\"basePriceNet\":\"abc\"}")) {
            Answer a = call("PUT", p.token(), bad);
            assertThat(a.status()).as(bad).isEqualTo(400);
            assertThat(a.tree().path("code").asString()).as(bad).isEqualTo("VALIDATION_FAILED");
            assertThat(a.tree().path("errors").size()).as(bad).isEqualTo(1);
        }
        for (String ok : List.of("{\"radiusKm\":5}", "{\"radiusKm\":300}", "{\"leadDays\":0}", "{\"leadDays\":14}",
                "{\"basePriceNet\":\"0\",\"pricePerKmNet\":\"0\"}")) {
            assertThat(call("PUT", p.token(), ok).status()).as(ok).isEqualTo(200);
        }
    }

    @Test
    void staleVersionIs409() throws Exception {
        Partner p = partner(true, true, true);
        Answer first = call("PUT", p.token(), "{\"depotCode\":\"KRK\",\"version\":0}");
        assertThat(first.status()).isEqualTo(200);
        long v = first.tree().path("version").asLong();

        Answer stale = call("PUT", p.token(), "{\"radiusKm\":80,\"version\":" + (v - 1 < 0 ? 99 : v - 1) + "}");

        assertThat(stale.status()).isEqualTo(409);
        assertThat(call("GET", p.token(), null).tree().path("radiusKm").asInt()).isEqualTo(50);
        assertThat(call("PUT", p.token(), "{\"radiusKm\":80,\"version\":" + v + "}").status()).isEqualTo(200);
        assertThat(call("PUT", p.token(), "{\"radiusKm\":90,\"version\":" + v + "}").status()).as("version moved on").isEqualTo(409);
    }

    @Test
    void platformScopeIs403() throws Exception {
        String planner = TestJwts.bearer(UUID.randomUUID().toString(), CARRIER.toString(), "LOGISTICS_PLANNER", "CARRY,PLATFORM");
        for (String method : List.of("GET", "PUT")) {
            Answer a = call(method, planner, "{\"enabled\":false}");
            assertThat(a.status()).as(method).isEqualTo(403);
            assertThat(a.tree().path("code").asString()).isEqualTo("FLEET_ACCESS_DENIED");
        }
    }

    @Test
    void settingsOfOnePartnerAreInvisibleToAnother() throws Exception {
        Partner a = partner(true, true, true);
        Partner b = partner(true, true, true);
        assertThat(call("PUT", a.token(), ENABLE).status()).isEqualTo(200);

        assertThat(call("GET", b.token(), null).tree().path("enabled").asBoolean()).isFalse();
        assertThat(call("GET", a.token(), null).tree().path("enabled").asBoolean()).isTrue();
    }

    @Test
    void auditWritten() throws Exception {
        Partner p = partner(true, true, true);
        assertThat(call("PUT", p.token(), ENABLE).status()).isEqualTo(200);
        assertThat(call("PUT", p.token(), ENABLE).status()).as("nothing changed").isEqualTo(200);
        assertThat(call("PUT", p.token(), "{\"radiusKm\":80}").status()).isEqualTo(200);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT action, entity_type, entity_id, before::text AS before, after::text AS after
                FROM fleet_audit WHERE carrier_company_id = ? ORDER BY at, id""", p.company());
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(r -> assertThat(r).containsEntry("action", "SELF_DELIVERY_UPDATED")
                .containsEntry("entity_type", "SELF_DELIVERY").containsEntry("entity_id", p.company().toString()));
        JsonNode second = json.tree((String) rows.get(1).get("after"));
        assertThat(second.path("radiusKm").asInt()).isEqualTo(80);
        assertThat(json.tree((String) rows.get(1).get("before")).path("radiusKm").asInt()).isEqualTo(50);
        assertThat(second.size()).as("only the changed field").isEqualTo(1);
    }

    @Test
    void sellerQuoteHidesDepotFromOtherCompanies() throws Exception {
        Partner p = partner(true, true, true);
        assertThat(call("PUT", p.token(), ENABLE).status()).isEqualTo(200);
        String body = "{\"sellerCompanyId\":\"" + p.company() + "\",\"buyerCompanyId\":\"" + UUID.randomUUID()
                + "\",\"pickupWarehouseId\":\"" + p.warehouse() + "\",\"dropOff\":{\"lat\":50.07,\"lon\":19.96},"
                + "\"totalWeightKg\":400,\"allowSellerCarrier\":true}";
        String buyer = TestJwts.bearer(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "PURCHASER", "BUY");
        String planner = TestJwts.bearer(UUID.randomUUID().toString(), CARRIER.toString(), "LOGISTICS_PLANNER", "CARRY,PLATFORM");
        JsonNode other = post("/api/v1/logistics/quotes", buyer, body);
        JsonNode own = post("/api/v1/logistics/quotes", p.token(), body);
        JsonNode staff = post("/api/v1/logistics/quotes", planner, body);

        assertThat(other.path("carrier").path("mode").asString()).isEqualTo("SELLER");
        for (String k : List.of("depot", "matrixSource", "quoteSource", "transitMinutes")) {
            assertThat(other.has(k)).as(k).isFalse();
            assertThat(own.has(k)).as("seller " + k).isTrue();
            assertThat(staff.has(k)).as("staff " + k).isTrue();
        }
        assertThat(other.path("breakdown").has("totalMin")).isFalse();
        assertThat(other.path("km").asDouble()).isEqualTo(Math.rint(other.path("km").asDouble()));
        assertThat(other.path("breakdown").path("distanceKm").asDouble())
                .isEqualTo(Math.rint(other.path("breakdown").path("distanceKm").asDouble()));
        assertThat(other.has("quoteId") && other.has("priceNet") && other.has("earliestDeliveryDate")
                && other.has("validUntil")).isTrue();
        assertThat(other.has("soloCostNet")).as("cost hidden from other companies").isFalse();
        assertThat(staff.has("soloCostNet")).as("staff sees the cost").isTrue();
        assertThat(other.path("carrier").path("companyId").asString()).isEqualTo(p.company().toString());
        assertThat(own.path("breakdown").has("totalMin")).isTrue();
    }

    JsonNode post(String url, String token, String body) throws Exception {
        MockHttpServletResponse r = mvc.perform(MockMvcRequestBuilders.post(url).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString(UTF_8)).isEqualTo(200);
        return json.tree(r.getContentAsString(UTF_8));
    }
}
