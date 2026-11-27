package com.marianciuc.nexifly.analytics.service;

import static com.marianciuc.nexifly.analytics.service.Orders.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.LineRow;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Seller analytics: ABC/XYZ gating (note 13 §3.2), scorecard S_s (note 36 §3), sales trend. */
class SellerAnalyticsServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final UUID SELLER = UUID.randomUUID();
    static final UUID OTHER = UUID.randomUUID();

    final FactsDao facts = mock(FactsDao.class);
    final SellerAnalyticsService service = new SellerAnalyticsService(facts, Clock.fixed(NOW, ZoneOffset.UTC));

    // ------------------------------------------------------------------------------------------- ABC/XYZ

    @Test
    void abcNeedsNinetyDaysOfHistory() {
        when(facts.firstSellerOrder(SELLER)).thenReturn(null);
        assertThat(service.abcXyz(SELLER)).isEqualTo(new Dto.AbcXyzReport(0, List.of()));

        when(facts.firstSellerOrder(SELLER)).thenReturn(NOW.minus(Duration.ofDays(30)));
        assertThat(service.abcXyz(SELLER)).isEqualTo(new Dto.AbcXyzReport(30, List.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void T_AN_04_abcCountsOnlyValidOrdersOfTheWindow() {
        when(facts.firstSellerOrder(SELLER)).thenReturn(NOW.minus(Duration.ofDays(200)));
        OrderRow valid = order(NOW.minus(Duration.ofDays(3))).seller(SELLER).goods(100).build();
        OrderRow cancelled = order(NOW.minus(Duration.ofDays(4))).seller(SELLER).goods(100)
                .cancelled(NOW, "OUT_OF_STOCK").build();
        OrderRow noGoods = order(NOW.minus(Duration.ofDays(5))).seller(SELLER).noGoods().build();
        Orders.fake(facts, List.of(valid, cancelled, noGoods));
        when(facts.lines(any())).thenReturn(List.of(line(valid.orderId(), "offer-1", "Pszenica", 10, 100)));

        Dto.AbcXyzReport report = service.abcXyz(SELLER);

        ArgumentCaptor<Collection<UUID>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(facts).lines(ids.capture());
        assertThat(ids.getValue()).containsExactly(valid.orderId());
        assertThat(report.historyDays()).isEqualTo(200);
        assertThat(report.products()).singleElement().satisfies(p -> {
            assertThat(p.abc()).isEqualTo("A");
            assertThat(p.xyz()).isEqualTo("Z"); // one sale in 13 weeks: CV ≈ 3.46
            assertThat(p.revenue90d()).isEqualTo("1000.00"); // 10 × 100
        });
    }

    @Test
    void classifySkipsKeylessLinesAndIgnoresSalesOutsideTheWeeks() {
        UUID recent = UUID.randomUUID();
        UUID old = UUID.randomUUID();
        Map<UUID, Instant> placed = new HashMap<>();
        placed.put(recent, NOW.minus(Duration.ofDays(1)));
        placed.put(old, NOW.minus(Duration.ofDays(20 * 7)));
        List<LineRow> lines = new ArrayList<>();
        lines.add(new LineRow(recent, "l0", null, null, null, null, null, null, BigDecimal.ONE, "szt.", null,
                BigDecimal.TEN, null));
        // product id as key, no name → name = key; quantity unknown → 0
        lines.add(new LineRow(recent, "l1", null, "prod-1", null, null, null, null, null, "szt.", null,
                BigDecimal.valueOf(20), null));
        // only an order outside the 13 weeks and one of unknown date → weekly series all zero → CV null → Z
        lines.add(line(old, "offer-old", "Stary", 5, 10));
        lines.add(line(UUID.randomUUID(), "offer-old", "Stary", 5, 10));

        List<Dto.AbcProduct> products = SellerAnalyticsService.classify(lines, placed, NOW);

        assertThat(products).extracting(Dto.AbcProduct::offerId).containsExactly("offer-old", "prod-1");
        assertThat(products.get(0).revenue90d()).isEqualTo("100.00");
        assertThat(products.get(0).xyz()).isEqualTo("Z");
        assertThat(products.get(0).cvPct()).isZero();
        assertThat(products.get(1).productName()).isEqualTo("prod-1");
        assertThat(products.get(1).abc()).isEqualTo("B"); // cumulative share before = 100/120 ≥ 0.80
    }

    // ------------------------------------------------------------------------------------------- scorecard

    @Test
    void scorecardWeighsOtifWithReadinessAndComparesWithThePlatform() {
        List<OrderRow> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Instant at = NOW.minus(Duration.ofDays(2 + i));
            all.add(order(at).seller(SELLER).goods(100).delivered(at.plusSeconds(3600)).otif(true, true)
                    .pickups(1, i == 0 ? 1 : 0).build());
            Orders other = order(at).seller(OTHER).goods(100).delivered(at.plusSeconds(3600)).otif(true, true);
            all.add((i == 0 ? other.disputed(null) : other).build());
        }
        all.add(order(NOW.minus(Duration.ofDays(1))).goods(5).build()); // no seller: ignored
        Orders.fake(facts, all);

        Dto.SellerScorecard card = service.scorecard(SELLER);

        // S_s = 50·1 + 20·1 + 20·1 + 10·0.8 = 98
        assertThat(card.score()).isEqualTo(98.0);
        assertThat(card.ordersInWindow()).isEqualTo(5);
        assertThat(card.windowDays()).isEqualTo(90);
        assertThat(card.components()).extracting(Dto.ScoreComponent::id)
                .containsExactly("otif", "disputes", "cancellations");
        Dto.ScoreComponent otif = card.components().get(0);
        assertThat(otif.valuePct()).isEqualTo(100.0);
        assertThat(otif.weightPct()).isEqualTo(60.0);
        assertThat(otif.score()).isEqualTo(96.7); // (50·1 + 10·0.8) / 60
        assertThat(otif.count()).isEqualTo(5);
        assertThat(card.components().get(1).accepted()).isZero();
        assertThat(card.components().get(2).score()).isEqualTo(100.0);
        assertThat(card.history()).hasSize(6);
        // other seller: one dispute of five → 50 + 20 + 16 + 10 = 96; platform mean (98 + 96) / 2
        assertThat(card.history().get(5)).isEqualTo(new Dto.ProfitTrendPoint("2026-11", 98.0, 97.0));
        assertThat(card.history().get(0)).isEqualTo(new Dto.ProfitTrendPoint("2026-06", 0.0, 0.0));
    }

    @Test
    void scorecardWithoutOrdersHasNoScore() {
        Orders.fake(facts, List.of());
        Dto.SellerScorecard card = service.scorecard(SELLER);
        assertThat(card.score()).isNull();
        assertThat(card.ordersInWindow()).isZero();
        assertThat(card.components().get(0).score()).isZero();
        assertThat(card.components().get(0).valuePct()).isZero();
    }

    // ------------------------------------------------------------------------------------------- sales

    @Test
    void salesRejectsOutOfRangeMonths() {
        assertThatThrownBy(() -> service.sales(SELLER, 0)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.sales(SELLER, 25)).isInstanceOf(ValidationException.class);
    }

    @Test
    void salesSumsNetGoodsPerMonthWithoutCancellations() {
        Orders.fake(facts, List.of(
                order(Instant.parse("2026-10-05T10:00:00Z")).seller(SELLER).goods(300).build(),
                order(Instant.parse("2026-11-05T10:00:00Z")).seller(SELLER).goods(1000).build(),
                order(Instant.parse("2026-11-06T10:00:00Z")).seller(SELLER).goods(250).build(),
                order(Instant.parse("2026-11-07T10:00:00Z")).seller(SELLER).goods(900)
                        .cancelled(NOW, "BUYER").build(),
                order(Instant.parse("2026-11-08T10:00:00Z")).seller(OTHER).goods(800).build()));
        assertThat(service.sales(SELLER, 2)).containsExactly(new Dto.SalesTrendPoint("2026-10", 300.0),
                new Dto.SalesTrendPoint("2026-11", 1250.0));
    }

    private static LineRow line(UUID order, String offer, String name, int qty, int price) {
        return new LineRow(order, offer, offer, null, null, name, null, null, BigDecimal.valueOf(qty), "szt.",
                BigDecimal.valueOf(price), BigDecimal.valueOf((long) qty * price), null);
    }
}
