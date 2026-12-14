package com.marianciuc.nexifly.orders.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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
 * BL-57 / T-ORD-14: quote ranks inventory's sourcing options (logistic off → fallback tariff 619,50 per shipment,
 * so one warehouse beats a split even though inventory ranked the split first), exposes them as
 * {@code quotes[].sourcingOptions}, and checkout sends the chosen allocation in {@code ReserveStock.preferredAllocation}.
 */
@AutoConfigureMockMvc
class CheckoutSourcingIT extends IntegrationTest {

    static final String WH_A = "10000000-0000-0000-0000-00000000000a";
    static final String WH_B = "10000000-0000-0000-0000-00000000000b";

    @Autowired
    MockMvc mvc;

    UUID buyer;

    @BeforeEach
    void options() {
        buyer = UUID.randomUUID();
        sourcing.set(FakeOfferCatalog.AGRO, List.of(
                new Candidate(1, List.of(new Warehouse(WH_A, "SZC1", "Szczecin"), new Warehouse(WH_B, "POZ1", "Poznań")),
                        List.of(new Allocation(WH_A, FakeOfferCatalog.NPK, 40), new Allocation(WH_B, FakeOfferCatalog.NPK, 20))),
                new Candidate(2, List.of(new Warehouse(WH_B, "POZ1", "Poznań")),
                        List.of(new Allocation(WH_B, FakeOfferCatalog.NPK, 60))),
                // does not allocate the ordered quantity → ignored by orders (server-side guard)
                new Candidate(3, List.of(new Warehouse(WH_A, "SZC1", "Szczecin")),
                        List.of(new Allocation(WH_A, FakeOfferCatalog.NPK, 10)))));
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", TestJwts.builder().userId(UUID.randomUUID()).companyId(buyer)
                .roles("PURCHASER").email("anna@test").bearer()).contentType(MediaType.APPLICATION_JSON);
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expected) throws Exception {
        return json.readTree(mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    static String lines(int qty) {
        return "\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.NPK + "\",\"quantity\":" + qty + "}]";
    }

    @Test
    void quoteExposesRankedOptionsAndPricesTheChosenOne() throws Exception {
        JsonNode q = call(as(post("/api/v1/checkout/quote")).content("{\"locationId\":\"loc-main\"," + lines(60) + "}"), 200);
        JsonNode sq = q.path("quotes").get(0);
        JsonNode opts = sq.path("sourcingOptions");

        assertThat(opts).hasSize(2);
        assertThat(opts.get(0).path("chosen").asBoolean()).isTrue();
        assertThat(opts.get(0).path("warehouses")).hasSize(1);
        assertThat(opts.get(0).path("warehouses").get(0).path("code").asString()).isEqualTo("POZ1");
        assertThat(opts.get(0).path("soloCost").asString()).isEqualTo("619.50");
        assertThat(opts.get(1).path("chosen").asBoolean()).isFalse();
        assertThat(opts.get(1).path("shipments")).hasSize(2);
        assertThat(opts.get(1).path("soloCost").asString()).isEqualTo("1239.00");
        // the delivery price of the seller card is the chosen option's price (server tariff)
        assertThat(sq.path("price").asString()).isEqualTo(opts.get(0).path("price").asString()).isEqualTo("596.27");
        assertThat(sourcing.lastLines()).containsExactly(new SourcingCatalog.Line(FakeOfferCatalog.NPK, 60));
    }

    @Test
    void checkoutSendsChosenAllocationInReserveStock() throws Exception {
        JsonNode q = call(as(post("/api/v1/checkout/quote")).content("{\"locationId\":\"loc-main\"," + lines(60) + "}"), 200);
        String quoteId = q.path("quotes").get(0).path("quoteId").asString();
        // the chosen option is what was quoted, even if inventory now ranks differently
        sourcing.clear();

        JsonNode placed = call(as(post("/api/v1/checkout")).header("Idempotency-Key", "ik-src-1").content(
                "{\"locationId\":\"loc-main\"," + lines(60) + ",\"windows\":{},\"quoteIds\":[\"" + quoteId + "\"]}"), 201);
        UUID orderId = UUID.fromString(placed.path("orders").get(0).path("id").asString());

        JsonNode reserve = json.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ReserveStock'",
                String.class, orderId)).path("payload");
        JsonNode pa = reserve.path("preferredAllocation");
        assertThat(pa).hasSize(1);
        assertThat(pa.get(0).path("warehouseId").asString()).isEqualTo(WH_B);
        assertThat(pa.get(0).path("offerId").asString()).isEqualTo(FakeOfferCatalog.NPK);
        assertThat(pa.get(0).path("qty").asInt()).isEqualTo(60);
    }

    @Test
    void withoutOptionsReserveStockHasEmptyPreference() throws Exception {
        sourcing.clear();
        JsonNode placed = call(as(post("/api/v1/checkout")).header("Idempotency-Key", "ik-src-2").content(
                "{\"locationId\":\"loc-main\"," + lines(5) + ",\"windows\":{},\"quoteIds\":[]}"), 201);
        UUID orderId = UUID.fromString(placed.path("orders").get(0).path("id").asString());
        JsonNode reserve = json.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE aggregate_id = ? AND event_type = 'ReserveStock'",
                String.class, orderId)).path("payload");
        assertThat(reserve.path("preferredAllocation").isArray()).isTrue();
        assertThat(reserve.path("preferredAllocation")).isEmpty();
    }

    @Test
    void unreachableRequiredByIs422() throws Exception {
        // START = Fri 2026-11-20, fallback earliest date = Mon 2026-11-23
        JsonNode err = call(as(post("/api/v1/checkout/quote")).content(
                "{\"locationId\":\"loc-main\"," + lines(60) + ",\"requiredBy\":\"2026-11-21\"}"), 422);
        assertThat(err.path("code").asString()).isEqualTo("DELIVERY_DATE_UNREACHABLE");
        assertThat(err.path("detail").asString()).contains("2026-11-23");

        JsonNode ok = call(as(post("/api/v1/checkout/quote")).content(
                "{\"locationId\":\"loc-main\"," + lines(60) + ",\"requiredBy\":\"2026-11-23\"}"), 200);
        assertThat(ok.path("quotes").get(0).path("sourcingOptions").get(0).path("onTime").asBoolean()).isTrue();
    }
}
