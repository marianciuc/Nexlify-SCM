package com.marianciuc.nexifly.inventory.trade.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.JsonNode;

@Tag("integration")
class TradeReportIT extends TradeReportItBase {

    static final String RANGE = "from=2026-06-01&to=2026-07-31";

    String a;
    String b;
    String p1;
    String p2;

    void sampleSales() throws Exception {
        a = counterparty("Alfa");
        b = counterparty("Beta");
        p1 = product("S1", "Pierwszy");
        p2 = product("S2", "Drugi");
        fact("SALE", a, p1, "2026-06-10T10:00:00Z", 10, "100.00", "60.00");
        fact("SALE", a, p2, "2026-06-20T10:00:00Z", 5, "50.00", "20.00");
        // 00:30 on 1 July in Warsaw (UTC+2), still June in UTC: belongs to July
        fact("SALE", b, p1, "2026-06-30T22:30:00Z", 4, "80.00", "30.00");
    }

    JsonNode sales(String query, String roles) throws Exception {
        return json.readTree(mvc.perform(as(get(REPORTS + "/sales?" + query), company, roles, "")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void salesGroupedByCounterpartyProductAndMonth() throws Exception {
        sampleSales();

        JsonNode byCp = sales(RANGE + "&groupBy=counterparty", ADMIN);
        assertThat(byCp.get("content")).hasSize(2);
        JsonNode alfa = byCp.get("content").get(0);
        assertThat(alfa.get("label").asString()).isEqualTo("Alfa");
        assertThat(alfa.get("key").asString()).isEqualTo(a);
        assertThat(alfa.get("quantity").asLong()).isEqualTo(15);
        assertThat(dec(alfa.get("revenueNet"))).isEqualByComparingTo("150.00");
        assertThat(dec(alfa.get("cogsNet"))).isEqualByComparingTo("80.00");
        assertThat(dec(alfa.get("marginNet"))).isEqualByComparingTo("70.00");
        assertThat(dec(alfa.get("marginPct"))).isEqualByComparingTo("46.67");
        JsonNode beta = byCp.get("content").get(1);
        assertThat(beta.get("label").asString()).isEqualTo("Beta");
        assertThat(dec(beta.get("revenueNet"))).isEqualByComparingTo("80.00");
        assertThat(dec(beta.get("marginPct"))).isEqualByComparingTo("62.50");
        JsonNode totals = byCp.get("totals");
        assertThat(totals.get("quantity").asLong()).isEqualTo(19);
        assertThat(dec(totals.get("revenueNet"))).isEqualByComparingTo("230.00");
        assertThat(dec(totals.get("cogsNet"))).isEqualByComparingTo("110.00");
        assertThat(dec(totals.get("marginNet"))).isEqualByComparingTo("120.00");
        assertThat(dec(totals.get("marginPct"))).isEqualByComparingTo("52.17");
        assertThat(byCp.get("totalElements").asLong()).isEqualTo(2);

        JsonNode byProduct = sales(RANGE + "&groupBy=product", ADMIN);
        assertThat(byProduct.get("content").get(0).get("label").asString()).isEqualTo("S1 — Pierwszy");
        assertThat(byProduct.get("content").get(0).get("quantity").asLong()).isEqualTo(14);
        assertThat(dec(byProduct.get("content").get(0).get("revenueNet"))).isEqualByComparingTo("180.00");
        assertThat(dec(byProduct.get("content").get(0).get("marginPct"))).isEqualByComparingTo("50.00");
        assertThat(byProduct.get("content").get(1).get("label").asString()).isEqualTo("S2 — Drugi");

        JsonNode byMonth = sales(RANGE + "&groupBy=month", ADMIN);
        assertThat(byMonth.get("content")).hasSize(2);
        assertThat(byMonth.get("content").get(0).get("key").asString()).isEqualTo("2026-06");
        assertThat(dec(byMonth.get("content").get(0).get("revenueNet"))).isEqualByComparingTo("150.00");
        assertThat(byMonth.get("content").get(1).get("key").asString()).isEqualTo("2026-07");
        assertThat(byMonth.get("content").get(1).get("label").asString()).isEqualTo("2026-07");
        assertThat(dec(byMonth.get("content").get(1).get("revenueNet"))).isEqualByComparingTo("80.00");
    }

    @Test
    void pagingKeepsTotalsOverTheWholeSet() throws Exception {
        sampleSales();
        JsonNode second = sales(RANGE + "&size=1&page=1", ADMIN);
        assertThat(second.get("content")).hasSize(1);
        assertThat(second.get("content").get(0).get("label").asString()).isEqualTo("Beta");
        assertThat(second.get("totalElements").asLong()).isEqualTo(2);
        assertThat(second.get("totalPages").asInt()).isEqualTo(2);
        assertThat(dec(second.get("totals").get("revenueNet"))).isEqualByComparingTo("230.00");
        assertThat(sales(RANGE + "&size=100000", ADMIN).get("size").asInt()).isEqualTo(200);
    }

    @Test
    void filtersByCounterpartyAndProduct() throws Exception {
        sampleSales();
        JsonNode onlyAlfaP2 = sales(RANGE + "&counterpartyId=" + a + "&productId=" + p2 + "&groupBy=product", ADMIN);
        assertThat(onlyAlfaP2.get("content")).hasSize(1);
        assertThat(dec(onlyAlfaP2.get("totals").get("revenueNet"))).isEqualByComparingTo("50.00");
    }

    @Test
    void reversedAndOutOfRangeFactsAreLeftOut() throws Exception {
        sampleSales();
        fact("SALE", a, p1, "2026-08-01T10:00:00Z", 1, "999.00", "1.00"); // after the range
        fact("SALE", a, p1, "2026-05-31T21:59:59Z", 1, "999.00", "1.00"); // 23:59:59 on 31 May in Warsaw
        fact("PURCHASE", a, p1, "2026-06-10T10:00:00Z", 1, "999.00", null); // wrong kind
        jdbc.update("""
                INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id,
                    counterparty_id, warehouse_id, posted_at, base_quantity, amount_net, cost_net, reversed_at)
                VALUES (gen_random_uuid(), 'SALE', ?, gen_random_uuid(), gen_random_uuid(), ?::uuid, ?::uuid,
                    gen_random_uuid(), '2026-06-11T10:00:00Z', 7, 777.00, 1.00, now())""", company, p1, a);
        JsonNode r = sales(RANGE, ADMIN);
        assertThat(dec(r.get("totals").get("revenueNet"))).isEqualByComparingTo("230.00");
    }

    @Test
    void supervisorGetsMarginOperatorGets403() throws Exception {
        sampleSales();
        JsonNode row = sales(RANGE, "WAREHOUSE_SUPERVISOR").get("content").get(0);
        assertThat(row.has("cogsNet")).isTrue();
        assertThat(row.has("marginNet")).isTrue();
        assertThat(row.has("marginPct")).isTrue();
        mvc.perform(as(get(REPORTS + "/sales?" + RANGE), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isForbidden());
        mvc.perform(as(get(REPORTS + "/purchases?" + RANGE), company, "WAREHOUSE_OPERATOR", ""))
                .andExpect(status().isForbidden());
    }

    @Test
    void priceRoleWithoutCostGetsNoCostFields() throws Exception {
        sampleSales();
        JsonNode r = sales(RANGE, "PURCHASER");
        JsonNode row = r.get("content").get(0);
        assertThat(dec(row.get("revenueNet"))).isEqualByComparingTo("150.00");
        for (JsonNode node : new JsonNode[] {row, r.get("totals")}) {
            assertThat(node.has("cogsNet")).isFalse();
            assertThat(node.has("marginNet")).isFalse();
            assertThat(node.has("marginPct")).isFalse();
        }
    }

    @Test
    void purchaseReportAveragePrice() throws Exception {
        String s = counterparty("Dostawca");
        String p = product("PU1", "Towar");
        fact("PURCHASE", s, p, "2026-06-05T10:00:00Z", 10, "25.00", null);
        fact("PURCHASE", s, p, "2026-06-25T10:00:00Z", 5, "20.00", null);
        fact("SALE", s, p, "2026-06-25T10:00:00Z", 5, "500.00", "1.00");
        JsonNode r = json.readTree(mvc.perform(as(get(REPORTS + "/purchases?" + RANGE + "&groupBy=product"), company,
                "PURCHASER", "")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode row = r.get("content").get(0);
        assertThat(row.get("label").asString()).isEqualTo("PU1 — Towar");
        assertThat(row.get("quantity").asLong()).isEqualTo(15);
        assertThat(dec(row.get("amountNet"))).isEqualByComparingTo("45.00");
        assertThat(dec(row.get("avgNetPrice"))).isEqualByComparingTo("3.0000");
        assertThat(dec(r.get("totals").get("amountNet"))).isEqualByComparingTo("45.00");
        assertThat(dec(r.get("totals").get("avgNetPrice"))).isEqualByComparingTo("3.0000");
        assertThat(r.get("content")).hasSize(1);
    }

    @Test
    void rangeLongerThanAYearIs422() throws Exception {
        mvc.perform(as(get(REPORTS + "/sales?from=2025-01-01&to=2026-01-05"), company, ADMIN, ""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("TRADE_REPORT_RANGE_INVALID"));
        mvc.perform(as(get(REPORTS + "/purchases?from=2026-01-02&to=2026-01-01"), company, ADMIN, ""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("TRADE_REPORT_RANGE_INVALID"));
        // 366 days apart is still allowed
        mvc.perform(as(get(REPORTS + "/sales?from=2026-01-01&to=2027-01-02"), company, ADMIN, "")).andExpect(status().isOk());
        mvc.perform(as(get(REPORTS + "/sales?from=1999-12-31&to=2000-01-02"), company, ADMIN, ""))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales?from=2026-01-01&to=2100-12-32"), company, ADMIN, ""))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales?from=2099-12-01&to=2101-01-01"), company, ADMIN, ""))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales?groupBy=nonsense"), company, ADMIN, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales?format=xml"), company, ADMIN, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales"), company, ADMIN, "")).andExpect(status().isOk()); // current month
    }

    @Test
    void foreignCompanyDataNeverAppears() throws Exception {
        sampleSales();
        UUID other = UUID.randomUUID();
        String foreignCp = counterparty(other, "Obcy");
        fact(other, "SALE", foreignCp, p1, "2026-06-12T10:00:00Z", 100, "9999.00", "1.00");
        fact(other, "SALE", a, p1, "2026-06-12T10:00:00Z", 100, "9999.00", "1.00"); // even with our ids
        JsonNode mine = sales(RANGE, ADMIN);
        assertThat(mine.get("content")).hasSize(2);
        assertThat(dec(mine.get("totals").get("revenueNet"))).isEqualByComparingTo("230.00");
        JsonNode foreign = sales(RANGE + "&counterpartyId=" + foreignCp, ADMIN);
        assertThat(foreign.get("content")).isEmpty();
        assertThat(dec(foreign.get("totals").get("revenueNet"))).isEqualByComparingTo("0");
        assertThat(foreign.get("totals").has("marginPct")).isTrue();
        assertThat(foreign.get("totals").get("marginPct").isNull()).isTrue();
        assertThat(foreign.get("totalElements").asLong()).isZero();
    }

    MvcResult csv(String path, String roles) throws Exception {
        return mvc.perform(as(get(REPORTS + path), company, roles, "").accept("text/csv")).andExpect(status().isOk())
                .andReturn();
    }

    @Test
    void csvForNonCostRoleHasNoCostColumns() throws Exception {
        sampleSales();
        MvcResult res = csv("/sales?" + RANGE + "&format=csv", "PURCHASER");
        assertThat(res.getResponse().getContentType()).startsWith("text/csv");
        assertThat(res.getResponse().getHeader("Content-Disposition"))
                .isEqualTo("attachment; filename=\"sprzedaz-2026-06-01-2026-07-31.csv\"");
        String body = new String(res.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body).isEqualTo("﻿label;quantity;revenueNet\r\nAlfa;15;150.00\r\nBeta;4;80.00\r\n");

        String full = new String(csv("/sales?" + RANGE + "&format=csv", "COMPANY_FINANCE").getResponse()
                .getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(full).isEqualTo("﻿label;quantity;revenueNet;cogsNet;marginNet;marginPct\r\n"
                + "Alfa;15;150.00;80.00;70.00;46.67\r\nBeta;4;80.00;30.00;50.00;62.50\r\n");
    }

    @Test
    void purchaseCsv() throws Exception {
        String s = counterparty("Dostawca");
        String p = product("PU2", "Towar");
        fact("PURCHASE", s, p, "2026-06-05T10:00:00Z", 4, "10.00", null);
        MvcResult res = csv("/purchases?" + RANGE + "&format=csv", "PURCHASER");
        assertThat(res.getResponse().getHeader("Content-Disposition")).contains("zakupy-2026-06-01-2026-07-31.csv");
        assertThat(new String(res.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .isEqualTo("﻿label;quantity;amountNet;avgNetPrice\r\nDostawca;4;10.00;2.5000\r\n");
    }

    @Test
    void formulaLikeTextIsNeutralised() throws Exception {
        String evil = counterparty("=HYPERLINK(\"http://x\";\"y\")");
        String p = product("EV1", "Towar");
        fact("SALE", evil, p, "2026-06-05T10:00:00Z", 1, "10.00", "5.00");
        String body = new String(csv("/sales?" + RANGE + "&format=csv", ADMIN).getResponse().getContentAsByteArray(),
                StandardCharsets.UTF_8);
        assertThat(body).contains("\"'=HYPERLINK(\"\"http://x\"\";\"\"y\"\")\";1;10.00");
    }

    @Test
    void csvOverTenThousandRowsIs422() throws Exception {
        String s = counterparty("Hurt");
        jdbc.update("""
                INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id,
                    counterparty_id, warehouse_id, posted_at, base_quantity, amount_net)
                SELECT gen_random_uuid(), 'SALE', ?, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), ?::uuid,
                    gen_random_uuid(), '2026-06-10T10:00:00Z', 1, 1.00 FROM generate_series(1, 10001)""", company, s);
        mvc.perform(as(get(REPORTS + "/sales?" + RANGE + "&groupBy=product&format=csv"), company, ADMIN, "")
                        .accept("text/csv"))
                .andExpect(status().isUnprocessableContent());
        // the JSON page is still available and counts the groups
        JsonNode page = sales(RANGE + "&groupBy=product&size=5", ADMIN);
        assertThat(page.get("totalElements").asLong()).isEqualTo(10001);
        assertThat(page.get("content")).hasSize(5);
        mvc.perform(as(get(REPORTS + "/sales?" + RANGE + "&groupBy=counterparty&format=csv"), company, ADMIN, "")
                .accept("text/csv")).andExpect(header().exists("Content-Disposition"));
    }

    @Test
    void monthsAreChronologicalEvenWhenALaterMonthSellsMore() throws Exception {
        String a = counterparty("Alfa");
        String p = product("MO1", "Towar");
        fact("SALE", a, p, "2026-06-10T10:00:00Z", 1, "100.00", "1.00");
        fact("SALE", a, p, "2026-07-10T10:00:00Z", 1, "500.00", "1.00");
        fact("SALE", a, p, "2026-08-10T10:00:00Z", 1, "300.00", "1.00");
        JsonNode rows = sales(RANGE.replace("07-31", "08-31") + "&groupBy=month", ADMIN).get("content");
        assertThat(rows).extracting(r -> r.get("key").asString()).containsExactly("2026-06", "2026-07", "2026-08");
        JsonNode paged = sales(RANGE.replace("07-31", "08-31") + "&groupBy=month&size=1&page=1", ADMIN).get("content");
        assertThat(paged.get(0).get("key").asString()).isEqualTo("2026-07");
        String body = new String(csv("/sales?" + RANGE.replace("07-31", "08-31") + "&groupBy=month&format=csv", ADMIN)
                .getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body.indexOf("2026-06")).isPositive().isLessThan(body.indexOf("2026-07"))
                .isLessThan(body.indexOf("2026-08"));
        assertThat(body.indexOf("2026-07")).isLessThan(body.indexOf("2026-08"));
        // purchases too
        fact("PURCHASE", a, p, "2026-06-10T10:00:00Z", 1, "1.00", null);
        fact("PURCHASE", a, p, "2026-07-10T10:00:00Z", 1, "9.00", null);
        JsonNode pur = json.readTree(mvc.perform(as(get(REPORTS + "/purchases?" + RANGE + "&groupBy=month"), company, ADMIN,
                "")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("content");
        assertThat(pur.get(0).get("key").asString()).isEqualTo("2026-06");
    }

    @Test
    void upperBoundDayIsInclusiveInWarsawTime() throws Exception {
        String a = counterparty("Alfa");
        String p = product("UB1", "Towar");
        fact("SALE", a, p, "2026-06-30T21:30:00Z", 1, "10.00", "1.00"); // 23:30 on 30 June in Warsaw: in
        fact("SALE", a, p, "2026-06-30T22:30:00Z", 1, "200.00", "1.00"); // 00:30 on 1 July: out
        JsonNode r = sales("from=2026-06-01&to=2026-06-30", ADMIN);
        assertThat(dec(r.get("totals").get("revenueNet"))).isEqualByComparingTo("10.00");
    }

    @Test
    void hostileInputIsRejectedNeverA500() throws Exception {
        mvc.perform(as(get(REPORTS + "/sales?counterpartyId=not-a-uuid"), company, ADMIN, ""))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/purchases?productId=%27%3B--"), company, ADMIN, ""))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(REPORTS + "/sales?from=yesterday"), company, ADMIN, "")).andExpect(status().isBadRequest());
        JsonNode r = sales("page=-5&size=0", ADMIN);
        assertThat(r.get("page").asInt()).isZero();
        assertThat(r.get("size").asInt()).isEqualTo(1);
    }
}
