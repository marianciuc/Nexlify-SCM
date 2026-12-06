package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("integration")
class SalesOrderAvailabilityIT extends SalesOrderItBase {

    long reserved() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(reserved), 0) FROM batches WHERE seller_company_id = ?",
                Long.class, company);
    }

    @Test
    void availableNowSumsBatchesIgnoringRecalledAndExpired() throws Exception {
        String p = product("AV-1", "10.0");
        stock(p, wh, 6, null, false);
        stock(p, wh, 4, 30, false);
        stock(p, wh, 100, null, true);   // recalled
        stock(p, wh, 50, -1, false);     // expired yesterday
        stock(p, warehouse(), 70, null, false); // another warehouse
        String id = created(SO, body(line(p, 3)));
        get(id, SALES).andExpect(jsonPath("$.lines[0].availableNow").value(10))
                .andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(10))
                .andExpect(jsonPath("$.lines[0].shortage").value(false));
        // blocked and reserved units are not available
        jdbc.update("UPDATE batches SET blocked = 2, reserved = 1 WHERE seller_company_id = ? AND on_hand = 6", company);
        get(id, SALES).andExpect(jsonPath("$.lines[0].availableNow").value(7));
    }

    @Test
    void otherConfirmedOrdersReduceAvailabilityAfterOthers() throws Exception {
        String p = product("AV-2", "10.0");
        stock(p, wh, 10, null, false);
        String other = created(SO, body(line(p, 7)));
        // a draft does not count
        String mine = created(SO, body(line(p, 5)));
        get(mine, SALES).andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(10))
                .andExpect(jsonPath("$.lines[0].shortage").value(false));
        verb(other, "confirm").andExpect(status().isOk());
        get(mine, SALES).andExpect(jsonPath("$.lines[0].availableNow").value(10))
                .andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(3))
                .andExpect(jsonPath("$.lines[0].shortage").value(true));
        // partly issued: only the rest counts
        jdbc.update("UPDATE sales_order_lines SET issued_base = 4 WHERE order_id = ?::uuid", other);
        jdbc.update("UPDATE sales_orders SET status = 'PARTIALLY_ISSUED' WHERE id = ?::uuid", other);
        get(mine, SALES).andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(7))
                .andExpect(jsonPath("$.lines[0].shortage").value(false));
        // a cancelled order frees the stock; the other warehouse is not touched
        jdbc.update("UPDATE sales_orders SET status = 'CANCELLED' WHERE id = ?::uuid", other);
        get(mine, SALES).andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(10));
    }

    @Test
    void availabilityAfterOthersMayBeNegative() throws Exception {
        String p = product("AV-3", "10.0");
        stock(p, wh, 2, null, false);
        String other = created(SO, body(line(p, 9)));
        verb(other, "confirm").andExpect(status().isOk());
        String mine = created(SO, body(line(p, 1)));
        get(mine, SALES).andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(-7))
                .andExpect(jsonPath("$.lines[0].shortage").value(true));
    }

    @Test
    void thisOrderIsExcludedFromItself() throws Exception {
        String p = product("AV-4", "10.0");
        stock(p, wh, 10, null, false);
        String id = created(SO, body(line(p, 8)));
        verb(id, "confirm").andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(10))
                .andExpect(jsonPath("$.lines[0].shortage").value(false));
        get(id, SALES).andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(10));
    }

    @Test
    void sameProductOnTwoLinesCountsTogetherForShortage() throws Exception {
        String p = product("AV-5", "10.0");
        stock(p, wh, 10, null, false);
        String id = created(SO, body(line(p, 6), line(p, 6)));
        get(id, SALES).andExpect(jsonPath("$.lines[0].shortage").value(true))
                .andExpect(jsonPath("$.lines[1].shortage").value(true));
    }

    @Test
    void closedAndCancelledOrdersShowNoAvailability() throws Exception {
        String p = product("AV-6", "10.0");
        String id = created(SO, body(line(p, 1)));
        verb(id, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].availableNow").doesNotExist())
                .andExpect(jsonPath("$.lines[0].shortage").doesNotExist());
    }

    @Test
    void directOrdersNeverTouchBatchesReserved() throws Exception {
        String p = product("AV-7", "10.0");
        stock(p, wh, 10, null, false);
        long before = reserved();
        String id = created(SO, body(line(p, 4)));
        verb(id, "confirm").andExpect(status().isOk());
        assertThat(reserved()).isEqualTo(before);
        verb(id, "cancel").andExpect(status().isOk());
        assertThat(reserved()).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT SUM(on_hand) FROM batches WHERE seller_company_id = ?", Long.class, company))
                .isEqualTo(10L);
    }
}
