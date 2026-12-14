package com.marianciuc.nexifly.orders.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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
 * {@code GET /api/v1/orders} bounds (note 08 §6 {@code ?role=&status=&page=}, NFR-001 PERF-API): the response stays
 * the bare TS array, page/size/status/date window are server-side, and one page costs a constant number of SQL
 * statements however many orders it holds (no N+1 over lines, history, allocations, invoices, shipments, disputes).
 */
@AutoConfigureMockMvc
class OrdersListBoundsIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    EntityManagerFactory emf;

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b, UUID tenant, String roles) {
        return b.header("Authorization", TestJwts.builder().userId(UUID.randomUUID()).companyId(tenant)
                        .roles(roles.split(",")).email("anna@test").bearer())
                .contentType(MediaType.APPLICATION_JSON);
    }

    JsonNode call(MockHttpServletRequestBuilder b, int expectedStatus) throws Exception {
        String body = mvc.perform(b).andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return body.isBlank() ? null : json.readTree(body);
    }

    /** One checkout per call (one seller → one order), one minute apart so placedAt orders them. */
    List<String> placeOrders(UUID buyer, int n) throws Exception {
        List<String> numbers = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            clock.advance(Duration.ofMinutes(1));
            String body = "{\"locationId\":\"loc-main\",\"lines\":[{\"offerId\":\"" + FakeOfferCatalog.FOLIA
                    + "\",\"quantity\":6}],\"windows\":{},\"quoteIds\":[]}";
            JsonNode r = call(as(post("/api/v1/checkout"), buyer, "PURCHASER")
                    .header("Idempotency-Key", "ik-list-" + buyer + "-" + i).content(body), 201);
            numbers.add(r.path("orders").get(0).path("number").asString());
        }
        return numbers;
    }

    static List<String> numbers(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(o -> out.add(o.path("number").asString()));
        return out;
    }

    @Test
    void pageSizeStatusAndWindow_keepTheArrayShape() throws Exception {
        UUID buyer = UUID.randomUUID();
        List<String> placed = placeOrders(buyer, 3);
        List<String> newestFirst = List.of(placed.get(2), placed.get(1), placed.get(0));

        JsonNode all = call(as(get("/api/v1/orders").param("role", "buyer"), buyer, "PURCHASER"), 200);
        assertThat(all.isArray()).isTrue();
        assertThat(numbers(all)).containsExactlyElementsOf(newestFirst);

        JsonNode first = call(as(get("/api/v1/orders").param("role", "buyer").param("size", "2"), buyer, "PURCHASER"), 200);
        assertThat(numbers(first)).containsExactly(newestFirst.get(0), newestFirst.get(1));
        JsonNode second = call(as(get("/api/v1/orders").param("role", "buyer").param("size", "2").param("page", "1"),
                buyer, "PURCHASER"), 200);
        assertThat(numbers(second)).containsExactly(newestFirst.get(2));

        String status = all.get(0).path("status").asString();
        JsonNode byStatus = call(as(get("/api/v1/orders").param("role", "buyer").param("status", status.toLowerCase() + ",COMPLETED"),
                buyer, "PURCHASER"), 200);
        assertThat(byStatus).hasSize(3);
        assertThat(call(as(get("/api/v1/orders").param("role", "buyer").param("status", "COMPLETED"), buyer, "PURCHASER"), 200))
                .isEmpty();

        // window (Europe/Warsaw dates, inclusive): START is 2026-11-20
        assertThat(call(as(get("/api/v1/orders").param("role", "buyer").param("from", "2026-11-20").param("to", "2026-11-20"),
                buyer, "PURCHASER"), 200)).hasSize(3);
        assertThat(call(as(get("/api/v1/orders").param("role", "buyer").param("to", "2026-11-19"), buyer, "PURCHASER"), 200))
                .isEmpty();

        // seller side: same bounds
        JsonNode sales = call(as(get("/api/v1/orders").param("role", "seller").param("size", "1"), FakeOfferCatalog.MEGA,
                "SALES_MANAGER"), 200);
        assertThat(sales).hasSize(1);
        assertThat(sales.get(0).has("stage")).isTrue();
    }

    @Test
    void invalidBoundsAre400ValidationFailed() throws Exception {
        UUID buyer = UUID.randomUUID();
        for (String[] bad : new String[][]{{"size", "0"}, {"size", "201"}, {"page", "-1"}, {"status", "NOPE"}}) {
            JsonNode err = call(as(get("/api/v1/orders").param("role", "buyer").param(bad[0], bad[1]), buyer, "PURCHASER"), 400);
            assertThat(err.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        }
        call(as(get("/api/v1/orders").param("from", "2026-11-21").param("to", "2026-11-20"), buyer, "PURCHASER"), 400);
    }

    @Test
    void onePageCostsAConstantNumberOfStatements() throws Exception {
        UUID small = UUID.randomUUID();
        UUID large = UUID.randomUUID();
        placeOrders(small, 1);
        placeOrders(large, 6);

        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        long forOne = statements(stats, small);
        long forSix = statements(stats, large);
        stats.setStatisticsEnabled(false);

        assertThat(forSix).as("statements for 6 orders vs 1 order (N+1 would grow by ~6 per order)").isEqualTo(forOne);
    }

    long statements(Statistics stats, UUID buyer) throws Exception {
        stats.clear();
        JsonNode list = call(as(get("/api/v1/orders").param("role", "buyer"), buyer, "PURCHASER"), 200);
        assertThat(list).isNotEmpty();
        return stats.getPrepareStatementCount();
    }
}
