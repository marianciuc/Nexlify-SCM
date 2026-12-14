package com.marianciuc.nexifly.inventory.sourcing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** best-offers endpoint on the seed catalog (orders unreachable in tests → catalog prices, no delivery). */
class BestOffersIT extends IntegrationTestBase {

    static final String MASTER = "20000000-0000-0000-0000-000000000001";

    @Autowired
    JsonMapper json;

    @Test
    void buyerGetsOffersOfAllSellersRankedByLandedCost() throws Exception {
        String body = mvc.perform(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", MASTER)
                        .param("qty", "120").param("dropOffLocationId", "loc-main")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode r = json.readTree(body);
        assertThat(r.path("masterProductId").asString()).isEqualTo(MASTER);
        assertThat(r.path("qty").asInt()).isEqualTo(120); // on the MOQ/step grid of both seed offers (40, 6)
        assertThat(r.path("deliveryQuoted").asBoolean()).isFalse();
        JsonNode offers = r.path("offers");
        // both demo sellers (Agro-Pol S_s 92, Mega-Trade 88) are ranked; other tests' sellers have no score (< 40)
        assertThat(offers.size()).isGreaterThanOrEqualTo(2);
        BigDecimal previous = BigDecimal.ZERO;
        for (JsonNode o : offers) {
            if (o.path("partial").asBoolean()) continue;
            BigDecimal landed = new BigDecimal(o.path("landedUnitPrice").asString());
            assertThat(landed).isGreaterThanOrEqualTo(previous);
            assertThat(landed).isEqualByComparingTo(o.path("unitPrice").asString()); // no delivery quoted
            assertThat(o.path("offer").path("seller").path("score").asInt()).isGreaterThanOrEqualTo(40);
            previous = landed;
        }
        assertThat(offers.get(0).path("best").asBoolean()).isTrue();
        assertThat(offers.get(0).path("rank").asInt()).isEqualTo(1);
        // the spec's alias path answers the same
        mvc.perform(buyer(get("/api/v1/catalog/products/{id}/best-offers", MASTER).param("qty", "120")))
                .andExpect(status().isOk());
    }

    @Test
    void sellersCannotRankAndUnknownProductIs404() throws Exception {
        mvc.perform(warehouse(get("/api/v1/catalog/master-products/{id}/best-offers", MASTER)))
                .andExpect(status().isForbidden());
        mvc.perform(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", "20000000-0000-0000-0000-0000000000ff")))
                .andExpect(status().isNotFound());
        mvc.perform(buyer(get("/api/v1/catalog/master-products/{id}/best-offers", MASTER).param("qty", "0")))
                .andExpect(status().is4xxClientError());
    }
}
