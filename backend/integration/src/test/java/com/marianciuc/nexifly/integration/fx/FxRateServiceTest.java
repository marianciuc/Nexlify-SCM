package com.marianciuc.nexifly.integration.fx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.Test;

class FxRateServiceTest {

    /** NBP calendar around the period: Fri 11 Dec published, 12/13 weekend, Mon 14 Dec = "today", not yet published. */
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T08:00:00Z"), ZoneId.of("Europe/Warsaw"));

    final List<String> calls = new CopyOnWriteArrayList<>();
    final Map<String, BigDecimal> published = new HashMap<>();
    boolean down;
    final FxRateSource source = new FxRateSource() {
        @Override
        public Optional<FxRate> fetch(String currency, LocalDate date) {
            calls.add(currency + date);
            if (down) {
                throw new FxUnavailableException("boom");
            }
            BigDecimal mid = published.get(currency + date);
            return mid == null ? Optional.empty() : Optional.of(new FxRate(currency, date, mid, "T/" + date));
        }

        @Override
        public String mode() {
            return "LIVE";
        }
    };
    final Map<String, Optional<FxRateCache.Entry>> store = new HashMap<>();
    final FxRateCache cache = new FxRateCache() {
        @Override
        public Optional<Entry> get(String mode, String currency, LocalDate date) {
            return store.getOrDefault(mode + currency + date, Optional.empty());
        }

        @Override
        public void put(String mode, String currency, LocalDate date, FxRate rate) {
            store.put(mode + currency + date, Optional.of(new Entry(rate)));
        }
    };
    final FxRateService service = new FxRateService(source, cache, CLOCK, 10);

    FxRateServiceTest() {
        published.put("EUR2026-12-11", new BigDecimal("4.4788"));
        published.put("EUR2026-12-10", new BigDecimal("4.4700"));
        published.put("EUR2026-12-14", new BigDecimal("4.5000"));
    }

    @Test
    void asOfWalksBackOverTheWeekendToTheLastPublishedDay() {
        FxRate r = service.asOf("eur", LocalDate.of(2026, 12, 13));

        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(r.mid()).isEqualByComparingTo("4.4788");
        assertThat(calls).containsExactly("EUR2026-12-13", "EUR2026-12-12", "EUR2026-12-11");
    }

    @Test
    void defaultDateIsTodayInWarsaw() {
        assertThat(service.asOf("EUR", null).date()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(service.mode()).isEqualTo("LIVE");
    }

    @Test
    void finishedDaysWithoutATableAreCachedAsNone_butTodayIsNot() {
        service.asOf("EUR", LocalDate.of(2026, 12, 13));
        calls.clear();
        service.asOf("EUR", LocalDate.of(2026, 12, 13));
        assertThat(calls).isEmpty();                                    // 13th, 12th and 11th all from the cache

        published.remove("EUR2026-12-14");                              // today, table not out yet
        FxRate r = service.asOf("EUR", LocalDate.of(2026, 12, 14));
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(store).doesNotContainKey("LIVEEUR2026-12-14");
        calls.clear();
        service.asOf("EUR", LocalDate.of(2026, 12, 14));
        assertThat(calls).containsExactly("EUR2026-12-14");             // asked again: it may appear at noon
    }

    @Test
    void vatRuleTakesTheLastBusinessDayBeforeTheTaxPoint() {
        // tax point Monday 14 Dec: the rate of Friday 11 Dec, never the tax point day itself
        FxRate r = service.forVatTaxPoint("EUR", LocalDate.of(2026, 12, 14));
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 11));
        // tax point Friday 11 Dec: the rate of Thursday 10 Dec although one of 11 Dec exists
        assertThat(service.forVatTaxPoint("EUR", LocalDate.of(2026, 12, 11)).date()).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void vatConversionConvertsNetAndVatSeparately() {
        var c = service.convertForVat("EUR", LocalDate.of(2026, 12, 14), new BigDecimal("100.005"), new BigDecimal("23.00"));

        assertThat(c.net()).isEqualByComparingTo("100.01");
        assertThat(c.netPln()).isEqualByComparingTo("447.92");          // 100.01 * 4.4788 = 447.9...
        assertThat(c.vatPln()).isEqualByComparingTo("103.01");          // 23.00 * 4.4788 = 103.0124
        assertThat(c.grossPln()).isEqualByComparingTo("550.93");
        assertThat(c.gross()).isEqualByComparingTo("123.01");
        assertThat(service.convertForVat("EUR", LocalDate.of(2026, 12, 14), BigDecimal.TEN, null).vatPln())
                .isEqualByComparingTo("0.00");
    }

    @Test
    void plnIsOneWithoutACall() {
        FxRate r = service.asOf("PLN", LocalDate.of(2026, 12, 13));
        assertThat(r.mid()).isEqualByComparingTo("1");
        assertThat(calls).isEmpty();
    }

    @Test
    void rejectsUnknownCurrenciesAndOutOfRangeDates() {
        assertThatThrownBy(() -> service.asOf("XXX", null)).isInstanceOf(ValidationException.class)
                .extracting("code").isEqualTo("FX_CURRENCY_UNSUPPORTED");
        assertThatThrownBy(() -> service.asOf(null, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.asOf("EUR", LocalDate.of(2026, 12, 15))).isInstanceOf(ValidationException.class)
                .extracting("code").isEqualTo("FX_DATE_INVALID");
        assertThatThrownBy(() -> service.asOf("EUR", LocalDate.of(2001, 1, 1))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.forVatTaxPoint("EUR", null)).isInstanceOf(ValidationException.class);
    }

    @Test
    void noRateWithinTheBoundIs404() {
        published.clear();
        assertThatThrownBy(() -> service.asOf("EUR", LocalDate.of(2026, 12, 11))).isInstanceOf(NotFoundException.class)
                .extracting("code").isEqualTo("FX_RATE_NOT_FOUND");
        assertThat(calls).hasSize(11);                                  // the day and 10 days back
    }

    @Test
    void anUnreachableSourceIs503() {
        down = true;
        assertThatThrownBy(() -> service.asOf("EUR", LocalDate.of(2026, 12, 11))).isInstanceOf(DomainException.class)
                .extracting("code").isEqualTo("DEPENDENCY_UNAVAILABLE");
    }
}
