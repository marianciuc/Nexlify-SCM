package com.marianciuc.nexifly.analytics.service;

import static com.marianciuc.nexifly.analytics.service.Orders.order;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.OrderRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Risk scores R_b / S_s (note 36 §2–3, T-AN-08): recomputation, tier/band change events, lazy read. */
class RiskScoreServiceTest {

    static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
    static final String LOCK_SQL = "SELECT pg_try_advisory_xact_lock(?)";
    static final UUID C1 = UUID.randomUUID();
    static final UUID C2 = UUID.randomUUID();
    static final UUID C3 = UUID.randomUUID();
    static final UUID C4 = UUID.randomUUID();

    final FactsDao facts = mock(FactsDao.class);
    final OutboxWriter outbox = mock(OutboxWriter.class);
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @BeforeEach
    void lock() {
        lockAcquired(true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void T_AN_08_recomputeScoresCompaniesAndPublishesOnlyChanges() {
        when(facts.companies()).thenReturn(List.of(
                company(C1, "Kupiec", "BUY", "LOW", null, NOW.minus(Duration.ofDays(400))),
                company(C2, "Sprzedawca", "SELL", "LOW", null, null),
                company(C3, "Przewoźnik", "CARRY", "LOW", null, null),
                company(C4, "Nowy", null, null, null, null)));
        when(facts.riskScores()).thenReturn(Map.of(
                C1, new FactsDao.ScoreRow(C1, BigDecimal.ZERO, "A", null, null, null, NOW, NOW.minus(Duration.ofHours(1))),
                C2, new FactsDao.ScoreRow(C2, null, null, null, BigDecimal.valueOf(50), null, NOW, null)));
        List<OrderRow> window = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Instant at = NOW.minus(Duration.ofDays(5 + i));
            window.add(order(at).seller(C2).goods(100).delivered(at.plusSeconds(3600)).otif(true, true).build());
        }
        window.add(order(NOW.minus(Duration.ofDays(3))).buyer(C4).goods(100).build());
        window.add(order(NOW.minus(Duration.ofDays(4))).buyer(C4).goods(100)
                .cancelled(NOW.minus(Duration.ofDays(1)), "PAYMENT_TIMEOUT").build());
        Orders.fake(facts, window);
        when(facts.invoicesOfBuyer(C4)).thenReturn(List.of(
                invoice(6000, 0, 6000, NOW.minus(Duration.ofDays(10)), null, true, false),
                invoice(3000, 3000, 0, NOW.minus(Duration.ofDays(40)), NOW.minus(Duration.ofDays(5)), false, false),
                invoice(100, 0, 100, NOW.minus(Duration.ofDays(20)), null, false, true),
                new FactsDao.InvoiceRow(C4, null, null, null, NOW.minus(Duration.ofDays(200)), null, true, false)));

        int scored = service(true).recompute();

        assertThat(scored).isEqualTo(3); // C3 neither buys nor sells
        verify(facts).saveRiskScore(C1, new BigDecimal("0.00"), "A", null, NOW);
        verify(facts).saveRiskScore(C2, null, null, new BigDecimal("100.00"), NOW);
        // C4: 30·0.5 (MEDIUM) + 25·1 (age 0) + 25·min(1, (1 + 2·1) / 3) + 20·min(1, 6000 / 5000) = 85 → D
        verify(facts).saveRiskScore(C4, new BigDecimal("85.00"), "D", null, NOW);
        verify(facts, never()).saveRiskScore(eq(C3), any(), any(), any(), any());

        // C1 kept tier A → no event; C2 crossed the 60 band; C4 scored for the first time
        verify(outbox, never()).write(anyString(), eq(C1), anyString(), anyString(), anyInt(), any(), any());
        verify(facts, never()).markRiskPublished(eq(C1), any());
        verify(facts).markRiskPublished(C4, NOW);
        Map<String, Object> seller = payload(C2, "SellerReliabilityScored");
        // note 36 §6 shape: badge (not booleans), factors, orders90d, computedAt
        assertThat(seller).containsOnlyKeys("companyId", "score", "badge", "factors", "orders90d", "computedAt")
                .containsEntry("score", 100.0).containsEntry("badge", "OK").containsEntry("orders90d", 5)
                .containsEntry("computedAt", NOW);
        assertThat((Map<String, Object>) seller.get("factors")).containsOnlyKeys("otif", "cancelRate", "disputeRate",
                "readyOnTime").containsEntry("otif", 1.0).containsEntry("cancelRate", 0.0);
        Map<String, Object> buyer = payload(C4, "CompanyRiskScored");
        assertThat(buyer).containsEntry("score", 85.0).containsEntry("tier", "D").containsEntry("previousTier", null)
                .containsEntry("ageDays", 0L).containsEntry("computedAt", NOW);
        assertThat(buyer.get("factors")).isEqualTo(Map.of("kyb", 0.5, "age", 1.0, "pay", 1.0, "exposure", 1.0));
    }

    @Test
    void unchangedTierIsRepublishedAsHeartbeatOnceTheLastPublicationIsOld() { // T-RISK-05, R8
        UUID quiet = UUID.randomUUID();
        UUID legacy = UUID.randomUUID();
        when(facts.companies()).thenReturn(List.of(
                company(C1, "Recent", "BUY", "LOW", null, NOW.minus(Duration.ofDays(400))),
                company(quiet, "Quiet", "BUY", "LOW", null, NOW.minus(Duration.ofDays(400))),
                company(legacy, "Legacy", "BUY", "LOW", null, NOW.minus(Duration.ofDays(400)))));
        when(facts.riskScores()).thenReturn(Map.of(
                C1, new FactsDao.ScoreRow(C1, BigDecimal.ZERO, "A", null, null, null, NOW, NOW.minus(Duration.ofHours(19))),
                quiet, new FactsDao.ScoreRow(quiet, BigDecimal.ZERO, "A", null, null, null, NOW.minus(Duration.ofDays(5)),
                        NOW.minus(Duration.ofHours(20))),
                // published before risk_published_at existed (V4): republished once to refresh orders' projection
                legacy, new FactsDao.ScoreRow(legacy, BigDecimal.ZERO, "A", null, null, null, NOW, null)));
        Orders.fake(facts, List.of());

        assertThat(service(true).recompute()).isEqualTo(3);

        verify(outbox, never()).write(anyString(), eq(C1), anyString(), anyString(), anyInt(), any(), any());
        verify(facts, never()).markRiskPublished(eq(C1), any());
        assertThat(payload(quiet, "CompanyRiskScored")).containsEntry("tier", "A").containsEntry("previousTier", "A")
                .containsEntry("computedAt", NOW);
        assertThat(payload(legacy, "CompanyRiskScored")).containsEntry("tier", "A").containsEntry("previousTier", "A");
        verify(facts).markRiskPublished(quiet, NOW);
        verify(facts).markRiskPublished(legacy, NOW);
    }

    @Test
    void sameBandAndNewSellersPublishNothing() {
        UUID fresh = UUID.randomUUID();
        when(facts.companies()).thenReturn(List.of(company(C2, "S", "SELL", "LOW", null, null),
                company(fresh, "N", "SELL", "LOW", null, null)));
        when(facts.riskScores()).thenReturn(Map.of(
                C2, new FactsDao.ScoreRow(C2, null, null, null, BigDecimal.valueOf(95), null, NOW, null)));
        List<OrderRow> window = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            window.add(order(NOW.minus(Duration.ofDays(5 + i))).seller(C2).goods(100).build());
        }
        Orders.fake(facts, window);

        assertThat(service(true).recompute()).isEqualTo(2);
        verify(facts).saveRiskScore(fresh, null, null, null, NOW);
        verifyNoInteractions(outbox);
    }

    @Test
    void sellerDroppingBelowFiveOrdersIsPublishedAsNew() {
        when(facts.companies()).thenReturn(List.of(company(C2, "S", "SELL", "LOW", null, null)));
        when(facts.riskScores()).thenReturn(Map.of(
                C2, new FactsDao.ScoreRow(C2, null, null, null, BigDecimal.valueOf(35), null, NOW, null)));
        Orders.fake(facts, List.of(order(NOW.minus(Duration.ofDays(2))).seller(C2).goods(100).build()));

        service(true).recompute();

        Map<String, Object> seller = payload(C2, "SellerReliabilityScored");
        assertThat(seller).containsEntry("badge", "NEW").containsEntry("score", null).containsEntry("orders90d", 1);
    }

    @Test
    void badgeBands() {
        assertThat(RiskScoreService.badge(null)).isEqualTo("NEW");
        assertThat(RiskScoreService.badge(39.9)).isEqualTo("EXCLUDED");
        assertThat(RiskScoreService.badge(40.0)).isEqualTo("LOW");
        assertThat(RiskScoreService.badge(59.99)).isEqualTo("LOW");
        assertThat(RiskScoreService.badge(60.0)).isEqualTo("OK");
    }

    @Test
    void anotherInstanceHoldingTheLockSkipsTheRun() {
        lockAcquired(false);
        assertThat(service(true).recompute()).isZero();
        verify(facts, never()).riskScores();
    }

    @Test
    void nightlyFailureIsLoggedNotThrown() {
        when(jdbc.queryForObject(eq(LOCK_SQL), eq(Boolean.class), ArgumentMatchers.<Object>any()))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        assertThatCode(() -> service(true).nightly()).doesNotThrowAnyException();
    }

    @Test
    void startupRecomputationCanBeSwitchedOff() {
        service(false).onStartup();
        verifyNoInteractions(jdbc, facts);

        service(true).onStartup();
        verify(facts).riskScores();
    }

    @Test
    void companyScoresRecomputeLazilyAndMapTheRows() {
        lockAcquired(false);
        UUID unscored = UUID.randomUUID();
        when(facts.riskScores()).thenReturn(Map.of(), Map.of(
                C1, new FactsDao.ScoreRow(C1, BigDecimal.valueOf(20), "A", BigDecimal.valueOf(40),
                        new BigDecimal("87.64"), null, NOW.minus(Duration.ofDays(1)), null),
                C2, new FactsDao.ScoreRow(C2, null, null, null, null, null, NOW.minus(Duration.ofDays(3)), null)));
        when(facts.companies()).thenReturn(List.of(
                company(C2, "Beta", "SELL", "HIGH", NOW.minus(Duration.ofDays(100)), null),
                new FactsDao.Company(C1, null, null, "BUY", null, NOW.minus(Duration.ofDays(10)), null, false),
                company(unscored, "Gamma", "BUY", "LOW", null, null)));

        List<Dto.CompanyRiskScore> rows = service(true).companyScores();

        verify(jdbc).queryForObject(eq(LOCK_SQL), eq(Boolean.class), ArgumentMatchers.<Object>any());
        assertThat(rows).containsExactly(
                new Dto.CompanyRiskScore(C1.toString(), C1.toString(), "", "A", "MEDIUM", 87.6,
                        new Dto.ScoreChange(60, 80), true, "2026-11-25"),
                new Dto.CompanyRiskScore(C2.toString(), "Beta", "123", null, "HIGH", null, null, false,
                        "2026-11-23"));
    }

    @Test
    void companyScoresUseStoredScoresWithoutRecomputing() {
        when(facts.riskScores()).thenReturn(Map.of(
                C1, new FactsDao.ScoreRow(C1, BigDecimal.TEN, "A", null, null, null, NOW, NOW)));
        when(facts.companies()).thenReturn(List.of(company(C1, "K", "BUY", "LOW", NOW.minus(Duration.ofDays(100)), null)));
        assertThat(service(true).companyScores()).singleElement()
                .matches(r -> r.scoreChange() == null && !r.isNew() && "2026-11-26".equals(r.updatedAt()));
        verifyNoInteractions(jdbc);
    }

    private RiskScoreService service(boolean recomputeOnStartup) {
        return new RiskScoreService(facts, outbox, jdbc, clock, recomputeOnStartup, tx, Duration.ofHours(20));
    }

    private void lockAcquired(boolean acquired) {
        when(jdbc.queryForObject(eq(LOCK_SQL), eq(Boolean.class), ArgumentMatchers.<Object>any())).thenReturn(acquired);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> payload(UUID company, String eventType) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq("Company"), eq(company), eq(RiskScoreService.TOPIC), eq(eventType), eq(1), eq(company),
                payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    private static FactsDao.Company company(UUID id, String name, String caps, String kyb, Instant verifiedAt,
                                            Instant registeredAt) {
        return new FactsDao.Company(id, name, name == null ? null : "123", caps, kyb, registeredAt, verifiedAt, false);
    }

    private static FactsDao.InvoiceRow invoice(long gross, long paid, long balance, Instant issued, Instant paidAt,
                                               boolean overdue, boolean cancelled) {
        return new FactsDao.InvoiceRow(C4, BigDecimal.valueOf(gross), BigDecimal.valueOf(paid),
                BigDecimal.valueOf(balance), issued, paidAt, overdue, cancelled);
    }
}
