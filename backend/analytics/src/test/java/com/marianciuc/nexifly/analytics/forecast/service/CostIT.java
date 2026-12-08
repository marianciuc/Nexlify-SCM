package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CostRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.CostsView;

/** Revenue, cost and margin per product and channel (spec §5.15), on every plan. */
class CostIT extends ForecastServiceItBase {

    static final Instant IN = Instant.parse("2026-11-10T10:00:00Z");

    @Autowired
    CostService service;

    void wz(UUID company, UUID product, Instant at, int qty, String revenue, String cost) {
        jdbc.update("""
                INSERT INTO direct_sale_lines (document_id, product_id, company_id, posted_at, quantity, revenue_net,
                                               cost_net)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), product, company, Timestamp.from(at), qty,
                new BigDecimal(revenue), cost == null ? null : new BigDecimal(cost));
    }

    void order(UUID seller, Instant at, String status, Instant cancelledAt, String offer, int qty, String net,
               String cogs) {
        UUID order = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO order_facts (order_id, seller_company_id, buyer_company_id, status, submitted_at,
                                         cancelled_at)
                VALUES (?, ?, ?, ?, ?, ?)""", order, seller, UUID.randomUUID(), status, Timestamp.from(at),
                cancelledAt == null ? null : Timestamp.from(cancelledAt));
        jdbc.update("""
                INSERT INTO order_line_facts (order_id, line_key, offer_id, quantity, line_net, cogs_net)
                VALUES (?, 'l0', ?, ?, ?, ?)""", order, offer, qty, new BigDecimal(net),
                cogs == null ? null : new BigDecimal(cogs));
    }

    CostRow row(CostsView v, UUID product, String channel) {
        return v.items().stream()
                .filter(i -> i.productId().equals(product.toString()) && i.channel().equals(channel))
                .findFirst().orElseThrow();
    }

    @Test
    void directAndMarketSeparateAndSummed() {
        productDim(A, P1);
        wz(A, P1, IN, 4, "40.00", "24.00");
        wz(A, P1, IN.plusSeconds(60), 6, "60.00", "36.00");
        order(A, IN, "PAID", null, P1.toString(), 5, "80.00", "50.00");

        CostsView v = service.costs(A, null, null);

        assertThat(v.from()).isEqualTo("2026-09-10");
        assertThat(v.to()).isEqualTo("2026-12-08");
        assertThat(v.items()).extracting("channel").containsExactly("DIRECT", "MARKET", "ALL");
        CostRow direct = row(v, P1, "DIRECT");
        assertThat(direct.soldQty()).isEqualTo(10);
        assertThat(direct.revenueNet()).isEqualTo("100.00");
        assertThat(direct.costedRevenueNet()).isEqualTo("100.00");
        assertThat(direct.costNet()).isEqualTo("60.00");
        assertThat(direct.marginNet()).isEqualTo("40.00");
        assertThat(direct.marginPct()).isEqualTo(0.4);
        assertThat(direct.sku()).isEqualTo("SKU");
        CostRow market = row(v, P1, "MARKET");
        assertThat(market.soldQty()).isEqualTo(5);
        assertThat(market.revenueNet()).isEqualTo("80.00");
        assertThat(market.costNet()).isEqualTo("50.00");
        assertThat(market.marginNet()).isEqualTo("30.00");
        assertThat(market.marginPct()).isEqualTo(0.375);
        CostRow all = row(v, P1, "ALL");
        assertThat(all.soldQty()).isEqualTo(15);
        assertThat(all.revenueNet()).isEqualTo("180.00");
        assertThat(all.costNet()).isEqualTo("110.00");
        assertThat(all.marginNet()).isEqualTo("70.00");
        assertThat(all.marginPct()).isEqualTo(0.3889);
        assertThat(all.linesWithoutCost()).isZero();
    }

    @Test
    void linesWithoutCostCountedNotInMargin() {
        wz(A, P1, IN, 10, "100.00", "60.00");
        wz(A, P1, IN, 5, "50.00", null);
        order(A, IN, "PAID", null, P1.toString(), 2, "30.00", null);

        CostsView v = service.costs(A, null, null);

        CostRow direct = row(v, P1, "DIRECT");
        assertThat(direct.soldQty()).isEqualTo(15);
        assertThat(direct.revenueNet()).isEqualTo("150.00");
        // margin = costed revenue - cost, marginPct = margin / costed revenue: 100 - 60 = 40, 40 / 100
        assertThat(direct.costedRevenueNet()).isEqualTo("100.00");
        assertThat(new BigDecimal(direct.costedRevenueNet()).subtract(new BigDecimal(direct.costNet())))
                .isEqualByComparingTo(direct.marginNet());
        assertThat(direct.costNet()).isEqualTo("60.00");
        assertThat(direct.marginNet()).isEqualTo("40.00");
        assertThat(direct.marginPct()).isEqualTo(0.4);
        assertThat(direct.linesWithoutCost()).isEqualTo(1);
        CostRow market = row(v, P1, "MARKET");
        assertThat(market.linesWithoutCost()).isEqualTo(1);
        assertThat(market.revenueNet()).isEqualTo("30.00");
        assertThat(market.costedRevenueNet()).isEqualTo("0.00");
        assertThat(market.costNet()).isEqualTo("0.00");
        assertThat(market.marginNet()).isEqualTo("0.00");
        assertThat(market.marginPct()).isNull();
        assertThat(row(v, P1, "ALL").linesWithoutCost()).isEqualTo(2);
        assertThat(row(v, P1, "ALL").marginPct()).isEqualTo(0.4);
        assertThat(row(v, P1, "ALL").revenueNet()).isEqualTo("180.00");
        assertThat(row(v, P1, "ALL").costedRevenueNet()).isEqualTo("100.00");
    }

    @Test
    void marginPctNullWhenRevenueZero() {
        wz(A, P1, IN, 3, "0.00", "5.00");
        CostRow r = row(service.costs(A, null, null), P1, "DIRECT");
        assertThat(r.marginNet()).isEqualTo("-5.00");
        assertThat(r.marginPct()).isNull();
    }

    @Test
    void otherSellersMarketLinesIgnored() {
        order(B, IN, "PAID", null, P1.toString(), 5, "80.00", "50.00");                    // another seller
        order(A, IN, "CANCELLED", IN.plusSeconds(10), P1.toString(), 5, "80.00", "50.00");  // cancelled
        order(A, IN, "REJECTED", null, P1.toString(), 5, "80.00", "50.00");
        order(A, IN, "PAID", null, "not-a-uuid", 5, "80.00", "50.00");                     // not a product id
        order(A, Instant.parse("2025-01-10T10:00:00Z"), "PAID", null, P1.toString(), 5, "80.00", "50.00"); // outside
        wz(B, P1, IN, 9, "90.00", "10.00");
        wz(A, P2, IN, 1, "10.00", "6.00");
        jdbc.update("""
                INSERT INTO direct_sale_lines (document_id, product_id, company_id, posted_at, quantity, revenue_net,
                                               cost_net, reversed_at)
                VALUES (?, ?, ?, ?, 7, 70.00, 42.00, now())""", UUID.randomUUID(), P2, A, Timestamp.from(IN));

        CostsView v = service.costs(A, null, null);

        assertThat(v.items()).extracting("productId").containsOnly(P2.toString());
        assertThat(row(v, P2, "ALL").soldQty()).isEqualTo(1);
        assertThat(service.costs(B, null, null).items()).extracting("productId").containsOnly(P1.toString());
        assertThat(row(service.costs(B, null, null), P1, "MARKET").soldQty()).isEqualTo(5);
    }

    @Test
    void periodBoundsAreWarsawDaysAndInclusive() {
        wz(A, P1, Instant.parse("2026-10-31T23:30:00Z"), 1, "10.00", "5.00");   // 1 Nov Warsaw
        wz(A, P1, Instant.parse("2026-11-30T22:30:00Z"), 2, "20.00", "10.00");  // 30 Nov 23:30 Warsaw
        wz(A, P1, Instant.parse("2026-11-30T23:30:00Z"), 4, "40.00", "20.00");  // 1 Dec Warsaw: outside
        wz(A, P1, Instant.parse("2026-10-31T22:30:00Z"), 8, "80.00", "40.00");  // 31 Oct 23:30 Warsaw: outside

        CostRow r = row(service.costs(A, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), P1, "DIRECT");

        assertThat(r.soldQty()).isEqualTo(3);
        assertThat(r.revenueNet()).isEqualTo("30.00");
    }

    @Test
    void rangeIsValidated() {
        PurchasePriceIT.assertBad(() -> service.costs(A, LocalDate.of(2020, 1, 1), LocalDate.of(2026, 12, 8)));
        PurchasePriceIT.assertBad(() -> service.costs(A, LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 1)));
    }

    @Test
    void namesComeFromTheProductIdentityElseTheIdAndNeverFromInventory() {
        productDim(A, P1);
        wz(A, P1, IN, 1, "10.00", "5.00");
        wz(A, P2, IN, 1, "10.00", "5.00");

        CostsView v = service.costs(A, null, null);

        assertThat(row(v, P1, "ALL").sku()).isEqualTo("SKU");
        assertThat(row(v, P2, "ALL").name()).isEqualTo(P2.toString());
        assertThat(row(v, P2, "ALL").sku()).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(snapshots);
    }
}
