package com.marianciuc.nexifly.orders.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.orders.domain.entity.CompanyRiskEn;
import com.marianciuc.nexifly.orders.repository.CompanyDirectoryRepository;
import com.marianciuc.nexifly.orders.repository.CompanyRiskRepository;
import com.marianciuc.nexifly.orders.risk.RiskPolicy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** company_risk projection of {@code CompanyRiskScored} (note 36 §6, T-RISK-05) and its effect on R8. */
class ProjectionHandlerRiskTest {

    static final Instant NOW = Instant.parse("2026-11-28T03:00:05Z");
    static final UUID BUYER = UUID.randomUUID();

    final CompanyRiskRepository risks = mock(CompanyRiskRepository.class);
    final ProjectionHandler handler = new ProjectionHandler(risks, mock(CompanyDirectoryRepository.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("heartbeat with an unchanged tier refreshes computed_at, so R8 no longer downgrades the buyer")
    void heartbeatRefreshesComputedAt() {
        CompanyRiskEn stored = row("B", NOW.minus(Duration.ofHours(50)));
        when(risks.findById(BUYER)).thenReturn(Optional.of(stored));
        assertThat(r8(stored)).isTrue(); // 50 h old → stale before the heartbeat

        handler.onCompanyRiskScored(event("B", "B", NOW.minusSeconds(5)));

        CompanyRiskEn saved = saved();
        assertThat(saved.getTier()).isEqualTo("B");
        assertThat(saved.getComputedAt()).isEqualTo(NOW.minusSeconds(5));
        assertThat(saved.getScore()).isEqualByComparingTo("31.5");
        assertThat(saved.getAgeDays()).isEqualTo(400);
        assertThat(r8(saved)).isFalse();
    }

    @Test
    @DisplayName("an older event (redelivery / replay) never moves the projection back")
    void olderEventIsIgnored() {
        when(risks.findById(BUYER)).thenReturn(Optional.of(row("A", NOW.minus(Duration.ofHours(1)))));

        handler.onCompanyRiskScored(event("D", "A", NOW.minus(Duration.ofDays(2))));

        verify(risks, never()).save(any());
    }

    @Test
    @DisplayName("redelivery of the same event is idempotent; first event creates the row; missing computedAt = now")
    void sameEventTwiceAndFirstEvent() {
        when(risks.findById(BUYER)).thenReturn(Optional.of(row("C", NOW)));
        handler.onCompanyRiskScored(event("C", "C", NOW));
        assertThat(saved().getComputedAt()).isEqualTo(NOW);

        CompanyRiskRepository empty = mock(CompanyRiskRepository.class);
        when(empty.findById(BUYER)).thenReturn(Optional.empty());
        new ProjectionHandler(empty, mock(CompanyDirectoryRepository.class), Clock.fixed(NOW, ZoneOffset.UTC))
                .onCompanyRiskScored(new JsonMapper().readTree("""
                        {"companyId":"%s","tier":"A"}""".formatted(BUYER)));
        ArgumentCaptor<CompanyRiskEn> captor = ArgumentCaptor.forClass(CompanyRiskEn.class);
        verify(empty).save(captor.capture());
        assertThat(captor.getValue().getCompanyId()).isEqualTo(BUYER);
        assertThat(captor.getValue().getComputedAt()).isEqualTo(NOW);
        assertThat(captor.getValue().getScore()).isNull();
    }

    @Test
    void eventWithoutCompanyOrTierIsSkipped() {
        handler.onCompanyRiskScored(new JsonMapper().readTree("{\"tier\":\"A\"}"));
        handler.onCompanyRiskScored(new JsonMapper().readTree("{\"companyId\":\"%s\"}".formatted(BUYER)));
        verify(risks, never()).findById(any());
    }

    private static boolean r8(CompanyRiskEn r) {
        RiskPolicy.BuyerRisk buyer = new RiskPolicy.BuyerRisk(r.getTier(), null, r.getAgeDays(), r.getComputedAt());
        return RiskPolicy.evaluate(buyer, 0, BigDecimal.TEN, null, NOW).rules().contains("R8");
    }

    private CompanyRiskEn saved() {
        ArgumentCaptor<CompanyRiskEn> captor = ArgumentCaptor.forClass(CompanyRiskEn.class);
        verify(risks).save(captor.capture());
        return captor.getValue();
    }

    private static CompanyRiskEn row(String tier, Instant computedAt) {
        CompanyRiskEn r = new CompanyRiskEn();
        r.setCompanyId(BUYER);
        r.setTier(tier);
        r.setAgeDays(400);
        r.setComputedAt(computedAt);
        return r;
    }

    private static JsonNode event(String tier, String previousTier, Instant computedAt) {
        return new JsonMapper().readTree("""
                {"companyId":"%s","score":31.5,"tier":"%s","previousTier":"%s",
                 "factors":{"kyb":0.0,"age":0.0,"pay":0.0,"exposure":0.3},"ageDays":400,"computedAt":"%s"}
                """.formatted(BUYER, tier, previousTier, computedAt));
    }
}
