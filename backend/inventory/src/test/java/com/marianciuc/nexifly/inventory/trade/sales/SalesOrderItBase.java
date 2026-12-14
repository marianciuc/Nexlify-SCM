package com.marianciuc.nexifly.inventory.trade.sales;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Fresh company per test plus the builders of products, counterparties, warehouses, stock and orders. */
abstract class SalesOrderItBase extends IntegrationTestBase {

    static final String SO = "/api/v1/inventory/sales-orders";
    static final String CP = "/api/v1/inventory/counterparties";
    static final String ADMIN = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final String SALES = "SALES_MANAGER";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    String wh;
    String cp;

    @BeforeEach
    void freshCompany() throws Exception {
        company = UUID.randomUUID();
        wh = warehouse();
        cp = customer("");
    }

    String created(String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), company, ADMIN, "SELL").content(body))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    /** Inserted directly: the plan limits the number of warehouses created through the API. */
    String warehouse() {
        return warehouse(company);
    }

    String warehouse(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", id, owner,
                "W" + id.toString().substring(0, 6).toUpperCase());
        return id.toString();
    }

    String product(String sku, String salePrice) throws Exception {
        return created("/api/v1/inventory/products", "{\"sku\":\"" + sku + "\",\"name\":\"P " + sku + "\""
                + (salePrice == null ? "" : ",\"salePriceNet\":" + salePrice) + "}");
    }

    String customer(String extra) throws Exception {
        return created(CP, "{\"name\":\"Klient\",\"isCustomer\":true" + extra + "}");
    }

    void carton(String product, int factor) throws Exception {
        mvc.perform(as(put("/api/v1/inventory/products/" + product + "/units"), company, ADMIN, "")
                .content("[{\"unitCode\":\"karton\",\"factor\":" + factor + "}]")).andExpect(status().isOk());
    }

    void stock(String product, String warehouse, int qty, Integer expiresInDays, boolean recalled) {
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost, expires_at, recalled_at, status)
                VALUES (?, ?, ?::uuid, ?::uuid, ?, now(), ?, ?, 1.00, ?, ?, ?)""", UUID.randomUUID(), company, product,
                warehouse, "B-" + UUID.randomUUID().toString().substring(0, 8), qty, qty,
                expiresInDays == null ? null : Date.valueOf(LocalDate.now().plusDays(expiresInDays)),
                recalled ? java.sql.Timestamp.from(java.time.Instant.now()) : null, recalled ? "RECALLED" : "ACTIVE");
    }

    static String line(String product, String unit, Object qty, String price, String discount) {
        return "{\"productId\":\"%s\",\"unit\":%s,\"quantity\":%s,\"netPrice\":%s,\"discountPct\":%s}".formatted(product,
                unit == null ? "null" : "\"" + unit + "\"", qty, price, discount);
    }

    static String line(String product, int qty) {
        return line(product, null, qty, "null", "null");
    }

    String bodyFor(String counterparty, String warehouse, String... lines) {
        return "{\"counterpartyId\":%s,\"warehouseId\":%s,\"orderDate\":\"2026-06-15\",\"lines\":[%s]}".formatted(
                counterparty == null ? "null" : "\"" + counterparty + "\"",
                warehouse == null ? "null" : "\"" + warehouse + "\"", String.join(",", List.of(lines)));
    }

    String body(String... lines) {
        return bodyFor(cp, wh, lines);
    }

    ResultActions create(String body) throws Exception {
        return mvc.perform(as(post(SO), company, SALES, "").content(body));
    }

    String draft(String... lines) throws Exception {
        String res = create(body(lines)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    ResultActions verb(String id, String verb) throws Exception {
        return mvc.perform(as(post(SO + "/" + id + "/" + verb), company, SALES, ""));
    }

    ResultActions get(String id, String roles) throws Exception {
        return mvc.perform(as(get(SO + "/" + id), company, roles, ""));
    }

    static String join(List<String> lines) {
        return lines.stream().collect(Collectors.joining(","));
    }
}
