package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

import tools.jackson.databind.JsonNode;

/** The sales report over facts written by real WZ postings (the report's own IT inserts facts directly). */
@Tag("integration")
class SalesReportFlowIT extends SalesIssueItBase {

    JsonNode report(String roles) throws Exception {
        LocalDate today = LocalDate.now(NexlifyTime.ZONE);
        String url = "/api/v1/inventory/trade-reports/sales?from=" + today.minusDays(1) + "&to=" + today.plusDays(1);
        return tree(mvc.perform(as(get(url), company, roles, "")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
    }

    @Test
    void partialIssueCountsOnlyIssuedPart() throws Exception {
        String p = product("RF-1", null);
        batch(p, 20, "B1", null, "3.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        postDraft(issued(order), 4);

        JsonNode totals = report(SUPERVISOR).get("totals");
        assertThat(totals.get("quantity").asLong()).isEqualTo(4);
        assertThat(new BigDecimal(totals.get("revenueNet").asString())).isEqualByComparingTo("40.00");
        assertThat(new BigDecimal(totals.get("cogsNet").asString())).isEqualByComparingTo("12.00");
        assertThat(new BigDecimal(totals.get("marginNet").asString())).isEqualByComparingTo("28.00");
        assertThat(new BigDecimal(totals.get("marginPct").asString())).isEqualByComparingTo("70.00");
    }

    @Test
    void reversedWzDisappearsFromReport() throws Exception {
        String p = product("RF-2", null);
        batch(p, 20, "B1", null, "3.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        String first = issued(order);
        postDraft(first, 4);
        String second = issued(order);
        postDraft(second, 6);
        assertThat(new BigDecimal(report(SUPERVISOR).get("totals").get("revenueNet").asString()))
                .isEqualByComparingTo("100.00");

        storno(first, SUPERVISOR).andExpect(status().isNoContent());

        JsonNode totals = report(SUPERVISOR).get("totals");
        assertThat(totals.get("quantity").asLong()).isEqualTo(6);
        assertThat(new BigDecimal(totals.get("revenueNet").asString())).isEqualByComparingTo("60.00");
    }

    @Test
    void costIsSnapshotAfterLaterCostChange() throws Exception {
        String p = product("RF-3", null);
        batch(p, 20, "B1", null, "3.00");
        String order = confirmed(line(p, null, 10, "10.00", "null"));
        postDraft(issued(order), 4);
        // a later cost correction (PZK) moves the batch cost, not the cost frozen on the posted WZ
        jdbc.update("UPDATE batches SET unit_cost = 9.00 WHERE seller_company_id = ? AND batch_no = 'B1'", company);

        assertThat(new BigDecimal(report(SUPERVISOR).get("totals").get("cogsNet").asString()))
                .isEqualByComparingTo("12.00");
    }

    @Test
    void documentWithoutOrderIsNotInSales() throws Exception {
        String p = product("RF-4", null);
        batch(p, 10, "B1", null, "1.00");
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("id", "l1");
        l.put("productId", p);
        l.put("batchNo", "B1");
        l.put("quantity", 3);
        l.put("price", "0");
        String plain = wzBody(null, List.of(l)).replace("\"id\":null,", "");
        postWz(plain, SUPERVISOR).andExpect(status().isOk());

        JsonNode r = report(SUPERVISOR);
        assertThat(r.get("content")).isEmpty();
        assertThat(r.get("totals").get("quantity").asLong()).isZero();
    }
}
