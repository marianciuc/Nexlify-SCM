package com.marianciuc.nexifly.integration.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class JpaFxRateCacheTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 11);
    final FxRateRepository repo = mock(FxRateRepository.class);
    final JpaFxRateCache cache = new JpaFxRateCache(repo, Clock.fixed(Instant.parse("2026-12-14T08:00:00Z"), ZoneOffset.UTC));

    @Test
    void storesAndReadsAPublishedRate() {
        cache.put("LIVE", "EUR", DAY, new FxRate("EUR", DAY, new BigDecimal("4.4788"), "241/A/NBP/2026"));
        ArgumentCaptor<FxRateEn> saved = ArgumentCaptor.forClass(FxRateEn.class);
        verify(repo).save(saved.capture());
        FxRateEn e = saved.getValue();
        assertThat(e.isPublished()).isTrue();
        assertThat(e.getSource()).isEqualTo("LIVE");
        assertThat(e.getFetchedAt()).isEqualTo(Instant.parse("2026-12-14T08:00:00Z"));

        when(repo.findById(new FxRateEn.Key("LIVE", "EUR", DAY))).thenReturn(Optional.of(e));
        assertThat(cache.get("LIVE", "EUR", DAY).orElseThrow().rate().mid()).isEqualByComparingTo("4.4788");
    }

    @Test
    void storesADayWithoutATableAsNone() {
        cache.put("LIVE", "EUR", DAY, null);
        ArgumentCaptor<FxRateEn> saved = ArgumentCaptor.forClass(FxRateEn.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().isPublished()).isFalse();
        assertThat(saved.getValue().getMid()).isNull();

        when(repo.findById(any())).thenReturn(Optional.of(saved.getValue()));
        assertThat(cache.get("LIVE", "EUR", DAY).orElseThrow().rate()).isNull();
    }

    @Test
    void unknownKeysAndBrokenStoresAreMisses() {
        when(repo.findById(any())).thenReturn(Optional.empty());
        assertThat(cache.get("LIVE", "EUR", DAY)).isEmpty();

        when(repo.findById(any())).thenThrow(new IllegalStateException("db down"));
        assertThat(cache.get("LIVE", "EUR", DAY)).isEmpty();
        when(repo.save(any())).thenThrow(new IllegalStateException("db down"));
        cache.put("LIVE", "EUR", DAY, null);                          // swallowed
    }
}
