package com.marianciuc.nexifly.integration.fx;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * WS-9: the real NBP Web API (read-only, key-less). Excluded from {@code test} and {@code check}; run on demand with
 * {@code ./gradlew liveTest}. 2026-12-11 (Friday) has table 241/A/NBP/2026, 2026-12-13 (Sunday) has none.
 */
@Tag("live")
class NbpLiveSmokeTest {

    private final NbpFxRateSource source = new NbpFxRateSource("https://api.nbp.pl", Duration.ofSeconds(10),
            JsonMapper.builder().build());

    @Test
    void publishedDayAndWeekend() {
        FxRate friday = source.fetch("EUR", LocalDate.of(2026, 12, 11)).orElseThrow();
        System.out.println("NBP LIVE: " + friday);
        assertThat(friday.mid()).isEqualByComparingTo(new BigDecimal("4.4788"));
        assertThat(friday.tableNo()).isEqualTo("241/A/NBP/2026");
        assertThat(source.fetch("EUR", LocalDate.of(2026, 12, 13))).isEmpty();
    }

    @Test
    void vatRuleOverTheRealCalendar() {
        FxRateService service = new FxRateService(source, new FxRateCache() {
            public java.util.Optional<Entry> get(String m, String c, LocalDate d) {
                return java.util.Optional.empty();
            }

            public void put(String m, String c, LocalDate d, FxRate r) {
            }
        }, Clock.system(ZoneId.of("Europe/Warsaw")), 10);

        FxRate r = service.forVatTaxPoint("EUR", LocalDate.of(2026, 12, 14));      // Monday: Friday's table

        System.out.println("NBP LIVE VAT rule 2026-12-14 -> " + r);
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 11));
    }
}
