package com.marianciuc.nexifly.inventory.fulfilment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.saga.ReservationService;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConfirmReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.GeoPoint;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.PreferredAllocation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;

import tools.jackson.databind.JsonNode;

/** Vault note 34 §9 / flow 48 step 7: pick lists = reservation lines of paid orders with batch, location and expiry. */
class PickListIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ReservationService reservations;

    UUID seller;
    UUID wh;
    String code;
    UUID offer;

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        code = "P" + seller.toString().substring(0, 4).toUpperCase();
        wh = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name, lat, lng) VALUES (?, ?, ?, ?, 52.2, 21.0)",
                wh, seller, code, "Magazyn " + code);
        offer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers, weight_kg)
                VALUES (?, ?, ?, ?, 'ACTIVE', 10.00, 6.00, '[{"minQty":1,"unitPrice":10.00}]', 2.5)""",
                offer, MASTER, seller, "SKU-" + offer.toString().substring(0, 8));
        batch("L-OLD", "B-03", 10, 20);
        batch("L-NEW", "A-01", 200, 100);
    }

    void batch(String batchNo, String location, int expiresInDays, int qty) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost, expires_at, location)
                VALUES (?, ?, ?, ?, ?, now(), ?, ?, 6.50, ?, ?)""", UUID.randomUUID(), seller, offer, wh, batchNo, qty,
                qty, java.sql.Date.valueOf(LocalDate.now().plusDays(expiresInDays)), location);
    }

    UUID paidOrder(int qty) {
        UUID orderId = UUID.randomUUID();
        reservations.reserve(new ReserveStock(orderId, "ZAM/PL/" + orderId.toString().substring(0, 6), seller, BALTYK,
                List.of(new Line(offer, null, "SKU", qty)), new GeoPoint(52.2, 21.0), Instant.now().plusSeconds(3600),
                List.of(new PreferredAllocation(wh, offer, qty))));
        reservations.confirm(new ConfirmReservation(orderId, null));
        return orderId;
    }

    MockHttpServletRequestBuilder operator(MockHttpServletRequestBuilder b) {
        return as(b, seller, "WAREHOUSE_OPERATOR", "SELL");
    }

    JsonNode call(MockHttpServletRequestBuilder request, ResultMatcher expected) throws Exception {
        String body = mvc.perform(request).andExpect(expected).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? null : JsonText.mapper().readTree(body);
    }

    @Test
    @DisplayName("FEFO pick list: two batches, sorted by location, remaining quantity, weight")
    void pickListOfAnOrder() throws Exception {
        UUID order = paidOrder(30);
        JsonNode list = call(operator(get("/api/v1/inventory/pick-lists/{id}", order)), status().isOk());
        assertThat(list.get("orderId").asString()).isEqualTo(order.toString());
        assertThat(list.get("warehouseCode").asString()).isEqualTo(code);
        assertThat(list.get("status").asString()).isEqualTo("PAID");
        assertThat(list.get("totalQuantity").asInt()).isEqualTo(30);
        assertThat(list.get("remainingQuantity").asInt()).isEqualTo(30);
        assertThat(list.get("weightKg").asDouble()).isEqualTo(75.0);
        JsonNode lines = list.get("lines");
        assertThat(lines.size()).isEqualTo(2);
        // FEFO took the 20 expiring units of L-OLD first; the walking path starts at A-01
        assertThat(lines.get(0).get("location").asString()).isEqualTo("A-01");
        assertThat(lines.get(0).get("batchNo").asString()).isEqualTo("L-NEW");
        assertThat(lines.get(0).get("quantity").asInt()).isEqualTo(10);
        assertThat(lines.get(1).get("batchNo").asString()).isEqualTo("L-OLD");
        assertThat(lines.get(1).get("quantity").asInt()).isEqualTo(20);
        assertThat(lines.get(1).get("expiresAt").asString()).isEqualTo(LocalDate.now().plusDays(10).toString());
        assertThat(lines.get(1).get("status").asString()).isEqualTo("PENDING");
        assertThat(lines.get(1).get("productName").asString()).isNotBlank();
    }

    @Test
    @DisplayName("Filters: orderId, delivery date, warehouse (code or id); 404 / 403 rules")
    void filtersAndAccess() throws Exception {
        UUID first = paidOrder(5);
        UUID second = paidOrder(7);
        JsonNode all = call(operator(get("/api/v1/inventory/pick-lists")), status().isOk());
        assertThat(all.size()).isEqualTo(2);
        JsonNode one = call(operator(get("/api/v1/inventory/pick-lists").param("orderId", second.toString())), status().isOk());
        assertThat(one.size()).isEqualTo(1);
        assertThat(one.get(0).get("totalQuantity").asInt()).isEqualTo(7);
        String day = Instant.parse(all.get(0).get("deliveryStart").asString())
                .atZone(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toLocalDate().toString();
        assertThat(call(operator(get("/api/v1/inventory/pick-lists").param("date", day)), status().isOk()).size()).isEqualTo(2);
        assertThat(call(operator(get("/api/v1/inventory/pick-lists").param("date", "2001-01-01")), status().isOk()).size()).isZero();
        assertThat(call(operator(get("/api/v1/inventory/pick-lists").param("warehouseId", code)), status().isOk()).size()).isEqualTo(2);
        assertThat(call(operator(get("/api/v1/inventory/pick-lists").param("warehouseId", wh.toString())), status().isOk()).size()).isEqualTo(2);
        call(operator(get("/api/v1/inventory/pick-lists").param("warehouseId", "NOPE")), status().isNotFound());
        call(operator(get("/api/v1/inventory/pick-lists").param("date", "31.12.2026")), status().isBadRequest());
        call(operator(get("/api/v1/inventory/pick-lists/{id}", UUID.randomUUID())), status().isNotFound());
        call(warehouse(get("/api/v1/inventory/pick-lists/{id}", first)), status().isNotFound());
        call(as(get("/api/v1/inventory/pick-lists"), seller, "SALES_MANAGER", "SELL"), status().isForbidden());
        call(buyer(get("/api/v1/inventory/pick-lists")), status().isForbidden());
    }
}
