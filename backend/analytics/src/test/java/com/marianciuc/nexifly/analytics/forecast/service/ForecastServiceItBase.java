package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;

import com.marianciuc.nexifly.analytics.forecast.ForecastItBase;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/** Data helpers of the forecast service ITs: rows written with SQL, a clean schema and the clock reset per test. */
public abstract class ForecastServiceItBase extends ForecastItBase {

    public static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000c0a1");
    public static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000c0b2");
    public static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    public static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    public static final UUID SUPPLIER = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    public static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
    /** Today (Tuesday 2026-12-08) → the last complete week starts Monday 2026-11-30. */
    public static final LocalDate AS_OF_WEEK = LocalDate.of(2026, 11, 30);
    public static final Actor ANNA = new Actor(UUID.fromString("00000000-0000-0000-0000-0000000000e1"), "anna@firma.pl");

    @BeforeEach
    protected void cleanForecastTables() {
        CLOCK.set(NOW);
        jdbc.execute("""
                TRUNCATE forecast_runs, forecast_results, forecast_audit, forecast_settings,
                         forecast_product_settings, product_dim, stock_snapshots, direct_sale_lines,
                         direct_purchase_lines, order_facts, order_line_facts, company_entitlements""");
    }

    /** Wednesday noon (Warsaw) of the week starting {@code monday}. */
    protected static Instant midWeek(LocalDate monday) {
        return monday.plusDays(2).atTime(LocalTime.NOON).atZone(NexlifyTime.ZONE).toInstant();
    }

    protected void sale(UUID company, UUID product, Instant postedAt, int qty) {
        jdbc.update("""
                INSERT INTO direct_sale_lines (document_id, product_id, company_id, posted_at, quantity,
                                               revenue_net, cost_net)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), product, company, Timestamp.from(postedAt), qty,
                new BigDecimal(qty * 10), new BigDecimal(qty * 6));
    }

    protected void reversedSale(UUID company, UUID product, Instant postedAt, int qty) {
        jdbc.update("""
                INSERT INTO direct_sale_lines (document_id, product_id, company_id, posted_at, quantity, reversed_at)
                VALUES (?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), product, company, Timestamp.from(postedAt), qty,
                Timestamp.from(postedAt.plusSeconds(3600)));
    }

    /** One direct sale of {@code qty} in each of the {@code weeks} complete weeks ending with {@code AS_OF_WEEK}. */
    protected void weeklySales(UUID company, UUID product, int weeks, int qty) {
        for (int i = 0; i < weeks; i++) {
            sale(company, product, midWeek(AS_OF_WEEK.minusWeeks(i)), qty);
        }
    }

    /** A marketplace order with one line per {@code offerIds} entry, each of {@code qty}. */
    protected void marketOrder(UUID seller, Instant submittedAt, String status, Instant cancelledAt, int qty,
                     String... offerIds) {
        UUID order = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO order_facts (order_id, seller_company_id, buyer_company_id, status, submitted_at,
                                         cancelled_at)
                VALUES (?, ?, ?, ?, ?, ?)""", order, seller, UUID.randomUUID(), status, Timestamp.from(submittedAt),
                cancelledAt == null ? null : Timestamp.from(cancelledAt));
        int i = 0;
        for (String offer : offerIds) {
            jdbc.update("""
                    INSERT INTO order_line_facts (order_id, line_key, offer_id, quantity, line_net)
                    VALUES (?, ?, ?, ?, 0)""", order, "l" + i++, offer, qty);
        }
    }

    protected void receipt(UUID company, UUID product, UUID supplier, String supplierName, UUID purchaseOrder,
                 Instant sentAt, Instant postedAt, int qty) {
        jdbc.update("""
                INSERT INTO direct_purchase_lines (document_id, product_id, company_id, supplier_id, supplier_name,
                    warehouse_id, document_number, purchase_order_id, purchase_order_number, order_date, sent_at,
                    posted_at, quantity, amount_net)
                VALUES (?, ?, ?, ?, ?, ?, 'PZ/1', ?, 'ZZ/1', ?, ?, ?, ?, ?)""", UUID.randomUUID(), product, company,
                supplier, supplierName, UUID.nameUUIDFromBytes("wh".getBytes()), purchaseOrder,
                sentAt.atZone(NexlifyTime.ZONE).toLocalDate(), Timestamp.from(sentAt), Timestamp.from(postedAt), qty,
                new BigDecimal(qty * 5));
    }

    protected void forecastPlan(UUID company) {
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
                VALUES (?, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', 1, now())""", company);
    }

    protected void startPlan(UUID company) {
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
                VALUES (?, 'START', 'MARKET', '', 1, now())""", company);
    }

    protected void productDim(UUID company, UUID product) {
        jdbc.update("""
                INSERT INTO product_dim (company_id, product_id, sku, name, base_unit, status, updated_at)
                VALUES (?, ?, 'SKU', 'Name', 'szt.', 'ACTIVE', now())""", company, product);
    }

    protected static InventorySnapshot snap(InventorySnapshot.ProductStock... products) {
        return new InventorySnapshot(NOW, List.of(products));
    }

    protected String text(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }

    protected int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }
}
