package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.ObjectMapper;

/** Fresh company per test plus the builders of products, suppliers, warehouses and purchase orders. */
abstract class PurchaseOrderItBase extends IntegrationTestBase {

    static final String PO = "/api/v1/inventory/purchase-orders";
    static final String CP = "/api/v1/inventory/counterparties";
    static final String ADMIN = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final String BUYER = "PURCHASER";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company;
    String wh;
    String supplier;

    @BeforeEach
    void freshCompany() throws Exception {
        company = UUID.randomUUID();
        wh = warehouse(company);
        supplier = supplier("");
    }

    String created(String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), company, ADMIN, "SELL").content(body))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    /** Inserted directly: the plan limits the number of warehouses created through the API. */
    String warehouse(UUID owner) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", id, owner,
                "W" + id.toString().substring(0, 6).toUpperCase());
        return id.toString();
    }

    String product(String sku) throws Exception {
        return created("/api/v1/inventory/products", "{\"sku\":\"" + sku + "\",\"name\":\"P " + sku + "\"}");
    }

    String supplier(String extra) throws Exception {
        return created(CP, "{\"name\":\"Dostawca\",\"isSupplier\":true" + extra + "}");
    }

    void carton(String product, int factor) throws Exception {
        mvc.perform(as(put("/api/v1/inventory/products/" + product + "/units"), company, ADMIN, "")
                .content("[{\"unitCode\":\"karton\",\"factor\":" + factor + "}]")).andExpect(status().isOk());
    }

    /** A posted purchase of {@code qty} base units for {@code amount} net. */
    void purchaseFact(String product, String counterparty, int qty, String amount, boolean reversed, int daysAgo) {
        jdbc.update("""
                INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id,
                                              counterparty_id, warehouse_id, posted_at, base_quantity, amount_net,
                                              reversed_at)
                VALUES (?, 'PURCHASE', ?, ?, ?, ?::uuid, ?::uuid, ?::uuid, now() - make_interval(days => ?), ?, ?::numeric,
                        CASE WHEN ? THEN now() ELSE NULL END)""", UUID.randomUUID(), company, UUID.randomUUID(),
                UUID.randomUUID(), product, counterparty, wh, daysAgo, qty, amount, reversed);
    }

    static String line(String product, String unit, Object qty, String price) {
        return "{\"productId\":\"%s\",\"unit\":%s,\"quantity\":%s,\"netPrice\":%s}".formatted(product,
                unit == null ? "null" : "\"" + unit + "\"", qty, price);
    }

    static String line(String product, int qty, String price) {
        return line(product, null, qty, price);
    }

    String bodyFor(String counterparty, String warehouse, String... lines) {
        return "{\"counterpartyId\":%s,\"warehouseId\":%s,\"orderDate\":\"2026-06-15\",\"lines\":[%s]}".formatted(
                counterparty == null ? "null" : "\"" + counterparty + "\"",
                warehouse == null ? "null" : "\"" + warehouse + "\"", String.join(",", List.of(lines)));
    }

    String body(String... lines) {
        return bodyFor(supplier, wh, lines);
    }

    ResultActions create(String body) throws Exception {
        return mvc.perform(as(post(PO), company, BUYER, "").content(body));
    }

    String draft(String... lines) throws Exception {
        String res = create(body(lines)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    ResultActions verb(String id, String verb) throws Exception {
        return mvc.perform(as(post(PO + "/" + id + "/" + verb), company, BUYER, ""));
    }

    ResultActions get(String id, String roles) throws Exception {
        return mvc.perform(as(get(PO + "/" + id), company, roles, ""));
    }
}
