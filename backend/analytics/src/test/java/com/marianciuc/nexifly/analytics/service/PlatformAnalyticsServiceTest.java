package com.marianciuc.nexifly.analytics.service;

import static com.marianciuc.nexifly.analytics.service.Orders.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.LineRow;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Platform KPIs (SCR-700/726, note 13 §3–§4): month deltas, insufficientData, shares and rankings. */
class PlatformAnalyticsServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final UUID B1 = UUID.randomUUID();
    static final UUID B2 = UUID.randomUUID();
    static final UUID S1 = UUID.randomUUID();
    static final UUID S2 = UUID.randomUUID();
    static final UUID S3 = UUID.randomUUID();

    final FactsDao facts = mock(FactsDao.class);
    final PlatformAnalyticsService service = new PlatformAnalyticsService(facts, Clock.fixed(NOW, ZoneOffset.UTC));

    final OrderRow o1 = order(at("2026-11-03")).buyer(B1).seller(S1).goods(1000).delivery(70).solo(100)
            .delivered(at("2026-11-10")).otif(true, true).build();
    final OrderRow o2 = order(at("2026-11-04")).buyer(B2).seller(S1).goods(500).delivery(60).solo(50)
            .delivered(at("2026-11-12")).otif(false, true).build();
    final OrderRow o3 = order(at("2026-11-05")).buyer(B1).seller(S1).goods(999)
            .cancelled(at("2026-11-06"), "OUT_OF_STOCK").build();
    /** submitted in October, delivered in November: counts for November deliveries and October GMV. */
    final OrderRow o4 = order(at("2026-10-20")).buyer(B1).seller(S1).goods(200).delivery(30).solo(50)
            .delivered(at("2026-11-02")).build();
    final OrderRow o5 = order(at("2026-10-05")).buyer(B2).seller(S2).goods(100).delivery(10)
            .delivered(at("2026-10-08")).otif(true, true).build();
    final OrderRow o6 = order(at("2026-11-20")).buyer(B1).seller(S1).goods(300).status("PAID").build();

    @BeforeEach
    void setUp() {
        when(facts.companiesRegistered(any(), any())).thenReturn(2L);
    }

    @Test
    void kpisOfAMonthWithDataAndDeltasAgainstThePreviousMonth() {
        Orders.fake(facts, List.of(o1, o2, o3, o4, o5, o6));
        runs(run("2026-11-10", "0.8", null, 200, 300, 500, 1500), run("2026-11-11", null, "0.6", null, null, null, null),
                run("2026-10-10", "0.5", null, null, null, null, null));

        Dto.PlatformKpis k = service.kpis("2026-11");

        assertThat(k.period()).isEqualTo("2026-11");
        assertThat(k.deliveries()).isEqualTo(3);
        assertThat(k.buyerSavings()).isEqualTo("50.00"); // 30 + max(0, −10) + 20
        assertThat(k.savingsVsSoloPct()).isEqualTo(-25.0); // 50 / (100 + 50 + 50)
        assertThat(k.otif()).isEqualTo(0.5); // o4 has unknown flags
        assertThat(k.otifDeltaPp()).isEqualTo(-50.0);
        assertThat(k.fillRate()).isEqualTo(0.7); // floor fill, else weight fill
        assertThat(k.fillDeltaPp()).isEqualTo(20.0);
        assertThat(k.co2AvoidedTonnes()).isEqualTo(1.0);
        assertThat(k.kmSaved()).isEqualTo(100.0);
        assertThat(k.gmv()).isEqualTo("1930.00"); // goods + delivery of non-cancelled November orders
        assertThat(k.gmvDeltaPct()).isEqualTo(467.6); // October: 230 + 110
        assertThat(k.activeCompanies()).isEqualTo(3);
        assertThat(k.newCompanies()).isEqualTo(2);
        assertThat(k.insufficientData()).isFalse();
    }

    @Test
    void emptyMonthIsInsufficientDataWithNullsInsteadOfZeros() { // ADR-018, T-AN-06
        Orders.fake(facts, List.of());
        Dto.PlatformKpis k = service.kpis(null);
        assertThat(k.period()).isEqualTo("2026-11");
        assertThat(k.insufficientData()).isTrue();
        assertThat(k.buyerSavings()).isNull();
        assertThat(k.savingsVsSoloPct()).isNull();
        assertThat(k.fillRate()).isNull();
        assertThat(k.fillDeltaPp()).isNull();
        assertThat(k.otif()).isNull();
        assertThat(k.otifDeltaPp()).isNull();
        assertThat(k.co2AvoidedTonnes()).isNull();
        assertThat(k.kmSaved()).isNull();
        assertThat(k.gmv()).isNull();
        assertThat(k.gmvDeltaPct()).isNull();
        assertThat(k.deliveries()).isZero();
    }

    @Test
    void zeroSoloCostGivesNoSavingsPercentage() { // zero division guard
        Orders.fake(facts, List.of(order(at("2026-11-03")).buyer(B1).seller(S1).goods(10).delivery(0).solo(0)
                .delivered(at("2026-11-04")).build()));
        Dto.PlatformKpis k = service.kpis("2026-11");
        assertThat(k.buyerSavings()).isEqualTo("0.00");
        assertThat(k.savingsVsSoloPct()).isNull();
        assertThat(k.otif()).isNull();
        assertThat(k.gmvDeltaPct()).isNull(); // no October GMV
        assertThat(k.insufficientData()).isTrue();
    }

    @Test
    void gmvOutcomeSplitsDeliveredInTransitAndUndelivered() {
        Orders.fake(facts, List.of(o1, o2, o3, o4, o5, o6));
        List<Dto.GmvOutcomePoint> points = service.gmvOutcome();
        assertThat(points).hasSize(6);
        assertThat(points.get(5)).isEqualTo(new Dto.GmvOutcomePoint("2026-11", 1630.0, 300.0, 999.0));
        assertThat(points.get(4)).isEqualTo(new Dto.GmvOutcomePoint("2026-10", 340.0, 0.0, 0.0));
        assertThat(points.get(0)).isEqualTo(new Dto.GmvOutcomePoint("2026-06", 0.0, 0.0, 0.0));
    }

    @Test
    void categorySharesKeepTopFourAndFoldTheRestIntoOther() {
        Orders.fake(facts, List.of(o1, o3));
        when(facts.lines(any())).thenReturn(List.of(line("a", "A", 500), line("b", "B", 200), line("c", "C", 100),
                line("d", "D", 80), line("e", "E", 50), line(null, null, 70)));
        Dto.CategoryShares shares = service.categoryShares("2026-11");
        assertThat(shares.items()).isEqualTo(6);
        assertThat(shares.slices()).containsExactly(new Dto.CategoryShare("a", "A", 0.5),
                new Dto.CategoryShare("b", "B", 0.2), new Dto.CategoryShare("c", "C", 0.1),
                new Dto.CategoryShare("d", "D", 0.08), new Dto.CategoryShare("other", "Inne", 0.12));
    }

    @Test
    void categorySharesOfAnEmptyMonthAreEmpty() {
        Orders.fake(facts, List.of());
        assertThat(service.categoryShares("2026-11")).isEqualTo(new Dto.CategoryShares(0, List.of()));
    }

    @Test
    void sellerScoresRankScoredSellersFirstAndListNewOnesWithoutScore() {
        Orders.fake(facts, List.of(o1, o2, o3, o4, o5, o6));
        when(facts.companyNames()).thenReturn(Map.of(S1, "Agro-Pol", S2, "Beta", S3, "Ceres", B1, "Kupiec"));
        when(facts.companies()).thenReturn(List.of(company(S1, "SELL"), company(S2, "SELL"), company(S3, "BUY,SELL"),
                company(B1, "BUY")));

        List<Dto.SellerScoreRow> rows = service.sellerScores();

        assertThat(rows).extracting(Dto.SellerScoreRow::name).containsExactly("Agro-Pol", "Beta", "Ceres");
        // S1: OTIF 1/2, seller-fault cancel 1/5 → 50·0.5 + 20·0.8 + 20 + 10 = 71
        assertThat(rows.get(0)).isEqualTo(new Dto.SellerScoreRow(S1.toString(), "Agro-Pol", 71.0, 0.5, 0.0, 5));
        assertThat(rows.get(1)).isEqualTo(new Dto.SellerScoreRow(S2.toString(), "Beta", null, null, null, 1));
        assertThat(rows.get(2)).isEqualTo(new Dto.SellerScoreRow(S3.toString(), "Ceres", null, null, null, 0));
    }

    @Test
    void gmvTrendComparesWithTheSameMonthOfLastYear() {
        OrderRow lastYear = order(at("2025-11-10")).buyer(B1).seller(S1).goods(400).build();
        Orders.fake(facts, List.of(o1, o2, o3, o4, o5, o6, lastYear));
        List<Dto.GmvTrendPoint> trend = service.gmvTrend();
        assertThat(trend).hasSize(6);
        assertThat(trend.get(5)).isEqualTo(new Dto.GmvTrendPoint("2026-11", 1930.0, 400.0));
        assertThat(trend.get(4)).isEqualTo(new Dto.GmvTrendPoint("2026-10", 340.0, 0.0));
    }

    @Test
    void newCompaniesPerMonth() {
        assertThat(service.newCompanies()).hasSize(6).allMatch(p -> p.count() == 2)
                .first().isEqualTo(new Dto.NewCompaniesPoint("2026-06", 2));
    }

    private void runs(FactsDao.RunRow... rows) {
        when(facts.planningRuns(any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(0);
            LocalDate to = inv.getArgument(1);
            return java.util.Arrays.stream(rows)
                    .filter(r -> !r.deliveryDate().isBefore(from) && r.deliveryDate().isBefore(to)).toList();
        });
    }

    private static FactsDao.RunRow run(String date, String fillFloor, String fillWeight, Integer kmTotal,
                                       Integer kmSolo, Integer co2Total, Integer co2Solo) {
        return new FactsDao.RunRow(LocalDate.parse(date), null, null, big(kmTotal), big(kmSolo), big(co2Total),
                big(co2Solo), fillFloor == null ? null : new BigDecimal(fillFloor),
                fillWeight == null ? null : new BigDecimal(fillWeight));
    }

    private static BigDecimal big(Integer v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }

    private static LineRow line(String category, String label, long net) {
        return new LineRow(UUID.randomUUID(), "l", "offer", null, null, "p", category, label, BigDecimal.ONE, "szt.",
                BigDecimal.valueOf(net), BigDecimal.valueOf(net), null);
    }

    private static FactsDao.Company company(UUID id, String caps) {
        return new FactsDao.Company(id, null, null, caps, "LOW", null, null, false);
    }

    private static Instant at(String date) {
        return Instant.parse(date + "T10:00:00Z");
    }
}
