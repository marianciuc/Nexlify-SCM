package com.marianciuc.nexifly.analytics.service;

import static com.marianciuc.nexifly.analytics.service.Orders.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;

/** SCR-101 buyer KPIs (note 13 §4): savings Σ(C_solo − P_delivery), OTIF, lead time, empty period. */
class BuyerAnalyticsServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final UUID BUYER = UUID.randomUUID();
    static final UUID S1 = UUID.randomUUID();
    static final UUID S2 = UUID.randomUUID();

    final FactsDao facts = mock(FactsDao.class);
    final BuyerAnalyticsService service = new BuyerAnalyticsService(facts, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void periodMustBeOneOf7_30_90() {
        assertThatThrownBy(() -> service.dashboard(BUYER, "14")).isInstanceOf(ValidationException.class);
    }

    @Test
    void emptyPeriodReturnsNullsNotZeros() { // ADR-018 / T-AN-06: no constant without data
        Orders.fake(facts, List.of());
        Dto.BuyerDashboardAnalytics d = service.dashboard(BUYER, null);
        assertThat(d.period()).isEqualTo("30");
        assertThat(d.empty()).isTrue();
        assertThat(d.savings()).isNull();
        assertThat(d.savingsDeltaPct()).isNull();
        assertThat(d.otifPct()).isNull();
        assertThat(d.otifTotal()).isZero();
        assertThat(d.leadTimeDays()).isNull();
        assertThat(d.fastestSeller()).isNull();
        assertThat(d.noDataSellers()).isEmpty();
        assertThat(d.months()).hasSize(6).allMatch(m -> m.value() == 0);
    }

    @Test
    void T_AN_01_dashboardComputesSavingsOtifAndLeadTime() {
        OrderRow b1 = order(day(1)).number("ZAM/1").buyer(BUYER).seller(S1).goods(1000).solo(100).delivery(70)
                .delivered(day(1).plus(Duration.ofHours(48))).otif(true, true).build();
        OrderRow b2 = order(day(5)).number("ZAM/2").buyer(BUYER).seller(S1).goods(500).delivery(20)
                .delivered(day(5).plus(Duration.ofHours(24))).otif(false, true).build();
        OrderRow b3 = order(day(10)).buyer(BUYER).seller(S1).goods(300).solo(40).delivery(50)
                .delivered(day(10).plus(Duration.ofHours(48))).otif(true, true).build();
        OrderRow b4 = order(day(15)).buyer(BUYER).seller(S2).goods(200).status("PAID").build();
        OrderRow cancelled = order(day(16)).buyer(BUYER).seller(S2).goods(9999)
                .cancelled(day(16), "PAYMENT_TIMEOUT").build();
        OrderRow noSeller = order(day(17)).buyer(BUYER).goods(100).build();
        OrderRow previous = order(Instant.parse("2026-10-10T12:00:00Z")).buyer(BUYER).seller(S1).goods(400)
                .solo(50).delivery(30).delivered(Instant.parse("2026-10-12T12:00:00Z")).build();
        OrderRow foreign = order(day(2)).buyer(UUID.randomUUID()).seller(S1).goods(7777).build();
        Orders.fake(facts, List.of(b1, b2, b3, b4, cancelled, noSeller, previous, foreign));
        when(facts.companyNames()).thenReturn(Map.of(S1, "Agro-Pol"));

        Dto.BuyerDashboardAnalytics d = service.dashboard(BUYER, " 30 ");

        assertThat(d.empty()).isFalse();
        // b1: 100 − 70 = 30; b3: max(0, 40 − 50) = 0; b2 has no solo cost
        assertThat(d.savings()).isEqualTo("30.00");
        assertThat(d.savingsDeltaPct()).isEqualTo(50.0); // previous period: 20
        assertThat(d.savingsByOrder()).extracting(Dto.SavingsByOrder::orderNumber)
                .containsExactly(b3.orderId().toString(), "ZAM/1");
        assertThat(d.savingsByOrder()).extracting(Dto.SavingsByOrder::savings).containsExactly("0.00", "30.00");
        assertThat(d.otifOnTime()).isEqualTo(2);
        assertThat(d.otifTotal()).isEqualTo(3);
        assertThat(d.otifPct()).isEqualTo(66.7);
        assertThat(d.leadTimeDays()).isEqualTo(1.7); // (48 + 24 + 48) / 3 h
        assertThat(d.fastestSeller()).isEqualTo(new Dto.FastestSeller("Agro-Pol", 1.7));
        assertThat(d.noDataSellers()).containsExactly(S2.toString());
        assertThat(d.months()).last().satisfies(m -> {
            assertThat(m.month()).isEqualTo("2026-11");
            assertThat(m.value()).isEqualTo(2100.0);
        });
    }

    @Test
    void savingsOnlyForDeliveredOrdersWithKnownCosts() {
        assertThat(BuyerAnalyticsService.savings(order(NOW).solo(10).delivery(5).build())).isNull();
        assertThat(BuyerAnalyticsService.savings(order(NOW).delivery(5).delivered(NOW).build())).isNull();
        assertThat(BuyerAnalyticsService.savings(order(NOW).solo(10).delivered(NOW).build())).isNull();
        assertThat(BuyerAnalyticsService.savings(order(NOW).solo(10).delivery(4).delivered(NOW).build()))
                .isEqualByComparingTo(BigDecimal.valueOf(6));
    }

    @Test
    void sellerNameFallsBackToIdOrDash() {
        assertThat(BuyerAnalyticsService.sellerName(null, Map.of())).isEqualTo("—");
        assertThat(BuyerAnalyticsService.sellerName(S1, Map.of())).isEqualTo(S1.toString());
        assertThat(BuyerAnalyticsService.sellerName(S1, Map.of(S1, "Agro-Pol"))).isEqualTo("Agro-Pol");
    }

    private static Instant day(int dayOfNovember) {
        return Instant.parse("2026-11-01T08:00:00Z").plus(Duration.ofDays(dayOfNovember - 1L));
    }
}
