package com.marianciuc.nexifly.inventory.trade;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.trade.sales.Availability;

/** The demo sales order of seeds V914 + V915 (+ V916) is coherent: totals add up, prices are above cost, stock covers it. */
@Tag("integration")
class DemoTradeSeedIT extends IntegrationTestBase {

    static final String ORDER = "91400000-0000-0000-0000-000000000030";

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Availability availability;

    @Test
    void seededSalesOrderIsPricedAboveCostAndIssuableInFull() {
        Map<String, Object> order = jdbc.queryForMap(
                "SELECT status, warehouse_id, total_net, total_vat, total_gross FROM sales_orders WHERE id = ?::uuid", ORDER);
        assertThat(order).containsEntry("status", "CONFIRMED");
        List<Map<String, Object>> lines = jdbc.queryForList("""
                SELECT l.product_id, l.base_quantity, l.net_price, l.line_net, l.line_vat, l.line_gross, p.unit_cost
                FROM sales_order_lines l JOIN products p ON p.id = l.product_id WHERE l.order_id = ?::uuid ORDER BY l.line_no""",
                ORDER);
        assertThat(lines).hasSize(2);
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal vat = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (Map<String, Object> l : lines) {
            assertThat((BigDecimal) l.get("net_price")).isGreaterThan((BigDecimal) l.get("unit_cost"));
            net = net.add((BigDecimal) l.get("line_net"));
            vat = vat.add((BigDecimal) l.get("line_vat"));
            gross = gross.add((BigDecimal) l.get("line_gross"));
        }
        assertThat((BigDecimal) order.get("total_net")).isEqualByComparingTo(net);
        assertThat((BigDecimal) order.get("total_vat")).isEqualByComparingTo(vat);
        assertThat((BigDecimal) order.get("total_gross")).isEqualByComparingTo(gross);

        Map<UUID, Availability.Level> stock = availability.compute(AGRO, (UUID) order.get("warehouse_id"),
                lines.stream().map(l -> (UUID) l.get("product_id")).toList(), UUID.fromString(ORDER));
        for (Map<String, Object> l : lines) {
            assertThat(stock.get((UUID) l.get("product_id")).now()).isGreaterThanOrEqualTo(((Number) l.get("base_quantity")).longValue());
        }
    }

    @Test
    void seededSalesOrderCarriesTheDemoAdvance() {
        // V916: the demo ZAL FZ/2026/12/0001 of 1000.00 keeps the demo order from being cancelled
        assertThat(jdbc.queryForObject("SELECT advance_gross FROM sales_orders WHERE id = ?::uuid", BigDecimal.class,
                ORDER)).isEqualByComparingTo("1000.00");
    }

    @Test
    void partnerSeedNumberIsCoveredByTheCounter() {
        // V918 inserted ZS/2026/12/0001 of Mega-Trade directly; V919 moves the counter so the next ZS is not a duplicate
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM sales_orders WHERE company_id = '00000000-0000-0000-0000-000000000030'
                  AND number = 'ZS/2026/12/0001'""", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT last_value FROM document_counters WHERE company_id = '00000000-0000-0000-0000-000000000030'
                  AND prefix = 'ZS' AND period = '2026/12'""", Integer.class)).isGreaterThanOrEqualTo(1);
    }
}
