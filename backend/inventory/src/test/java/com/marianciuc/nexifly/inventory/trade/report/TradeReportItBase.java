package com.marianciuc.nexifly.inventory.trade.report;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A fresh company per test, counterparties and products over the API, trade facts inserted with a chosen posting time. */
abstract class TradeReportItBase extends IntegrationTestBase {

    static final String ADMIN = "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR";
    static final String REPORTS = "/api/v1/inventory/trade-reports";

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    UUID company = UUID.randomUUID();
    int seq;

    String create(UUID owner, String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), owner, ADMIN, "SELL").content(body)).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    String counterparty(String name) throws Exception {
        return counterparty(company, name);
    }

    String counterparty(UUID owner, String name) throws Exception {
        return create(owner, "/api/v1/inventory/counterparties",
                json.writeValueAsString(java.util.Map.of("name", name, "isCustomer", true, "isSupplier", true)));
    }

    String product(String sku, String name) throws Exception {
        return create(company, "/api/v1/inventory/products", "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\"}");
    }

    void fact(UUID owner, String kind, String cp, String product, String postedAt, int qty, String amount, String cost) {
        jdbc.update("""
                INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id,
                    counterparty_id, warehouse_id, posted_at, base_quantity, amount_net, cost_net)
                VALUES (?, ?, ?, ?, ?, ?::uuid, ?::uuid, ?, ?::timestamptz, ?, ?::numeric, ?::numeric)""",
                UUID.randomUUID(), kind, owner, UUID.randomUUID(), UUID.randomUUID(), product, cp, UUID.randomUUID(),
                postedAt, qty, amount, cost);
        seq++;
    }

    void fact(String kind, String cp, String product, String postedAt, int qty, String amount, String cost) {
        fact(company, kind, cp, product, postedAt, qty, amount, cost);
    }

    static BigDecimal dec(JsonNode node) {
        return new BigDecimal(node.asString());
    }

    static String at(Instant when) {
        return when.toString();
    }
}
