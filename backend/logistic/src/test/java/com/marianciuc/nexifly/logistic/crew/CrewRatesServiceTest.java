package com.marianciuc.nexifly.logistic.crew;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.CrewRatesEn;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Crew rates of the carrier: configuration defaults until saved, stored row afterwards, invalid values rejected. */
class CrewRatesServiceTest {

    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    CrewRatesRepository repo = mock(CrewRatesRepository.class);
    CrewRatesService service;

    @BeforeEach
    void setUp() {
        LogisticsProperties props = new LogisticsProperties(CARRIER, null, null, null, null, null);
        service = new CrewRatesService(repo, new CrewRatesProperties(null, null, null),
                Clock.fixed(NOW, ZoneOffset.UTC));
        service.setAudit(mock(FleetAudit.class));
        when(repo.findById(CARRIER)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("no row: nexlify.logistic.crew.* defaults 180 / 45 / 1.5, updatedAt null")
    void defaults() {
        CrewRatesService.View v = service.view(SCOPE);
        assertThat(v.updatedAt()).isNull();
        assertThat(v.rates().overnightAllowance()).isEqualByComparingTo("180");
        assertThat(v.rates().secondDriverPerHour()).isEqualByComparingTo("45");
        assertThat(v.rates().overtimeFactor()).isEqualByComparingTo("1.5");
    }

    @Test
    @DisplayName("configured (env) defaults win over the built-in ones")
    void configuredDefaults() {
        CrewRatesService custom = new CrewRatesService(repo,
                new CrewRatesProperties(new BigDecimal("200"), new BigDecimal("50"), new BigDecimal("2")),
                Clock.systemUTC());
        assertThat(custom.current(CARRIER).overnightAllowance()).isEqualByComparingTo("200");
        assertThat(custom.current(CARRIER).overtimeFactor()).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("update: stores the carrier's row (scaled), the stored row is then current")
    void update() {
        CrewRatesService.View v = service.update(SCOPE, new BigDecimal("210.5"), new BigDecimal("52"), new BigDecimal("1.75"));

        ArgumentCaptor<CrewRatesEn> saved = ArgumentCaptor.forClass(CrewRatesEn.class);
        verify(repo).save(saved.capture());
        CrewRatesEn row = saved.getValue();
        assertThat(row.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(row.getOvernightAllowance()).isEqualTo(new BigDecimal("210.50"));
        assertThat(row.getSecondDriverPerHour()).isEqualTo(new BigDecimal("52.00"));
        assertThat(row.getOvertimeFactor()).isEqualTo(new BigDecimal("1.750"));
        assertThat(v.updatedAt()).isEqualTo(NOW);

        when(repo.findById(CARRIER)).thenReturn(Optional.of(row));
        assertThat(service.current(CARRIER).overnightAllowance()).isEqualByComparingTo("210.50");
        assertThat(service.view(SCOPE).updatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("negative rates, factor below 1 or missing values → 422 CREW_RATES_INVALID, nothing stored")
    void rejectsInvalid() {
        assertThatThrownBy(() -> service.update(SCOPE, new BigDecimal("-1"), BigDecimal.TEN, BigDecimal.ONE))
                .isInstanceOf(DomainException.class).hasMessageContaining("negative");
        assertThatThrownBy(() -> service.update(SCOPE, BigDecimal.TEN, new BigDecimal("-0.01"), BigDecimal.ONE))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> service.update(SCOPE, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("0.99")))
                .isInstanceOf(DomainException.class).hasMessageContaining("at least 1");
        assertThatThrownBy(() -> service.update(SCOPE, null, BigDecimal.TEN, BigDecimal.ONE))
                .isInstanceOf(DomainException.class);
        verify(repo, never()).save(any());
    }
}
