package com.marianciuc.nexifly.inventory.trade.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

import tools.jackson.databind.JsonNode;

@Tag("integration")
class CounterpartySummaryIT extends TradeReportItBase {

    static final String CP = "/api/v1/inventory/counterparties/";

    JsonNode summary(UUID owner, String id, String roles) throws Exception {
        return json.readTree(mvc.perform(as(get(CP + id + "/summary"), owner, roles, "")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    String warehouse() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, ?, 'Magazyn')", id, company,
                "W" + id.toString().substring(0, 6).toUpperCase());
        return id.toString();
    }

    void salesOrder(String cp, String wh, String status, String date) {
        jdbc.update("""
                INSERT INTO sales_orders (id, company_id, number, status, counterparty_id, warehouse_id, order_date,
                                          payment_term_days)
                VALUES (?, ?, ?, ?, ?::uuid, ?::uuid, ?::date, 14)""", UUID.randomUUID(), company,
                "ZS/" + UUID.randomUUID().toString().substring(0, 8), status, cp, wh, date);
    }

    void purchaseOrder(String cp, String wh, String status, String date) {
        jdbc.update("""
                INSERT INTO purchase_orders (id, company_id, number, status, counterparty_id, warehouse_id, order_date)
                VALUES (?, ?, ?, ?, ?::uuid, ?::uuid, ?::date)""", UUID.randomUUID(), company,
                "ZZ/" + UUID.randomUUID().toString().substring(0, 8), status, cp, wh, date);
    }

    void document(String cp, String wh, UUID owner, String date) {
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, status, warehouse_id, doc_date, created_by,
                                             created_at, counterparty_id)
                VALUES (?, ?, 'WZ', 'DRAFT', ?::uuid, ?::date, 'test', now(), ?::uuid)""", UUID.randomUUID(), owner, wh,
                date, cp);
    }

    @Test
    void turnoverOfLastTwelveMonthsOnly() throws Exception {
        String cp = counterparty("Klient");
        String other = counterparty("Inny");
        String p = product("SU1", "Towar");
        ZonedDateTime now = ZonedDateTime.now(NexlifyTime.ZONE);
        fact("SALE", cp, p, at(now.minusDays(5).toInstant()), 1, "100.00", "1.00");
        fact("SALE", cp, p, at(now.minusMonths(11).toInstant()), 1, "10.50", "1.00");
        fact("SALE", cp, p, at(now.minusMonths(13).toInstant()), 1, "1000.00", "1.00"); // too old
        fact("PURCHASE", cp, p, at(now.minusDays(5).toInstant()), 1, "7000.00", null); // not a sale
        fact("SALE", other, p, at(now.minusDays(5).toInstant()), 1, "3000.00", "1.00"); // somebody else
        jdbc.update("""
                INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id,
                    counterparty_id, warehouse_id, posted_at, base_quantity, amount_net, reversed_at)
                VALUES (gen_random_uuid(), 'SALE', ?, gen_random_uuid(), gen_random_uuid(), ?::uuid, ?::uuid,
                    gen_random_uuid(), now(), 1, 500.00, now())""", company, p, cp);

        JsonNode s = summary(company, cp, ADMIN);
        assertThat(dec(s.get("turnoverNet12m"))).isEqualByComparingTo("110.50");
        assertThat(s.get("counterpartyId").asString()).isEqualTo(cp);
        assertThat(dec(summary(company, counterparty("Nowy"), ADMIN).get("turnoverNet12m"))).isEqualByComparingTo("0");
    }

    @Test
    void openOrdersAndLastItems() throws Exception {
        String cp = counterparty("Klient");
        String other = counterparty("Inny");
        String wh = warehouse();
        salesOrder(cp, wh, "CONFIRMED", "2026-05-01");
        salesOrder(cp, wh, "PARTIALLY_ISSUED", "2026-05-02");
        salesOrder(cp, wh, "ISSUED", "2026-05-03");
        salesOrder(cp, wh, "DRAFT", "2026-05-04");
        salesOrder(other, wh, "CONFIRMED", "2026-05-05");
        purchaseOrder(cp, wh, "SENT", "2026-05-06");
        purchaseOrder(cp, wh, "RECEIVED", "2026-05-07");
        purchaseOrder(cp, wh, "PARTIALLY_RECEIVED", "2026-05-08");
        for (int i = 1; i <= 12; i++) {
            document(cp, wh, company, LocalDate.of(2026, 6, i).toString());
        }
        document(other, wh, company, "2026-06-30");
        // another company's documents and orders that reference our counterparty id never show up
        UUID foreign = UUID.randomUUID();
        String foreignWh = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?::uuid, ?, 'WFOR', 'Obcy')",
                foreignWh, foreign);
        document(cp, foreignWh, foreign, "2026-12-01");
        jdbc.update("""
                INSERT INTO sales_orders (id, company_id, number, status, counterparty_id, warehouse_id, order_date,
                                          payment_term_days)
                VALUES (?, ?, 'ZS/FOREIGN', 'CONFIRMED', ?::uuid, ?::uuid, '2026-12-01', 14)""", UUID.randomUUID(),
                foreign, cp, foreignWh);
        jdbc.update("""
                INSERT INTO purchase_orders (id, company_id, number, status, counterparty_id, warehouse_id, order_date)
                VALUES (?, ?, 'ZZ/FOREIGN', 'SENT', ?::uuid, ?::uuid, '2026-12-01')""", UUID.randomUUID(), foreign, cp,
                foreignWh);

        JsonNode s = summary(company, cp, ADMIN);
        assertThat(s.get("openSalesOrders").asLong()).isEqualTo(2);
        assertThat(s.get("openPurchaseOrders").asLong()).isEqualTo(2);
        assertThat(s.get("lastDocuments")).hasSize(10);
        assertThat(s.get("lastDocuments").get(0).get("docDate").asString()).isEqualTo("2026-06-12");
        assertThat(s.get("lastDocuments").get(9).get("docDate").asString()).isEqualTo("2026-06-03");
        assertThat(s.get("lastDocuments").get(0).get("type").asString()).isEqualTo("WZ");
        JsonNode orders = s.get("lastOrders");
        assertThat(orders).hasSize(7);
        assertThat(orders.get(0).get("kind").asString()).isEqualTo("PURCHASE");
        assertThat(orders.get(0).get("status").asString()).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(orders.get(6).get("kind").asString()).isEqualTo("SALES");
        assertThat(orders.get(6).get("orderDate").asString()).isEqualTo("2026-05-01");
    }

    @Test
    void foreignCounterpartyIs404() throws Exception {
        UUID other = UUID.randomUUID();
        String foreign = counterparty(other, "Obcy");
        mvc.perform(as(get(CP + foreign + "/summary"), company, ADMIN, "")).andExpect(status().isNotFound());
        mvc.perform(as(get(CP + UUID.randomUUID() + "/summary"), company, ADMIN, "")).andExpect(status().isNotFound());
        assertThat(summary(other, foreign, ADMIN).get("counterpartyId").asString()).isEqualTo(foreign);
    }

    @Test
    void operatorGetsSummaryWithoutTurnover() throws Exception {
        String cp = counterparty("Klient");
        String p = product("SU2", "Towar");
        fact("SALE", cp, p, at(Instant.now()), 1, "100.00", "1.00");
        JsonNode s = summary(company, cp, "WAREHOUSE_OPERATOR");
        assertThat(s.has("turnoverNet12m")).isFalse();
        assertThat(s.has("openSalesOrders")).isTrue();
        assertThat(summary(company, cp, "SALES_MANAGER").has("turnoverNet12m")).isTrue();
        mvc.perform(as(get(CP + cp + "/summary"), company, "DRIVER", "")).andExpect(status().isForbidden());
    }
}
