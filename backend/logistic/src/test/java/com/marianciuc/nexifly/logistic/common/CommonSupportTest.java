package com.marianciuc.nexifly.logistic.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Planning-side helpers: Warsaw local time, JSON columns, number sequences, error codes. */
class CommonSupportTest {

    @Nested
    class Time {

        private final LocalDate date = LocalDate.of(2026, 11, 27);   // CET, UTC+1

        @Test
        @DisplayName("today follows Europe/Warsaw, not UTC (23:30 UTC on 26.11 is already 27.11)")
        void todayInWarsaw() {
            // a real UTC clock (MutableClock ignores withZone and would read the UTC date)
            assertThat(TimeSupport.today(Clock.fixed(Instant.parse("2026-11-26T23:30:00Z"), ZoneOffset.UTC)))
                    .isEqualTo(date);
            assertThat(TimeSupport.today(Clock.fixed(Instant.parse("2026-11-26T22:30:00Z"), ZoneOffset.UTC)))
                    .isEqualTo(date.minusDays(1));
        }

        @Test
        @DisplayName("HH:mm of instants and of seconds after midnight (clamped to 00:00…23:59)")
        void hhmm() {
            assertThat(TimeSupport.hhmm((Instant) null)).isNull();
            assertThat(TimeSupport.hhmm(Instant.parse("2026-11-27T07:05:00Z"))).isEqualTo("08:05");
            assertThat(TimeSupport.hhmm(Instant.parse("2026-07-01T07:05:00Z"))).isEqualTo("09:05");   // CEST
            assertThat(TimeSupport.hhmm(6 * 3600 + 29.6)).isEqualTo("06:00");
            assertThat(TimeSupport.hhmm(6 * 3600 + 30.0)).isEqualTo("06:01");
            assertThat(TimeSupport.hhmm(30 * 3600)).isEqualTo("23:59");
            assertThat(TimeSupport.hhmm(-60)).isEqualTo("00:00");
            assertThat(TimeSupport.hhmmOfMinutes(605)).isEqualTo("10:05");
            assertThat(TimeSupport.hhmmOfMinutes(2000)).isEqualTo("23:59");
            assertThat(TimeSupport.hhmmOfMinutes(-5)).isEqualTo("00:00");
        }

        @ParameterizedTest
        @CsvSource(value = {"08:30, 510", "00:00, 0", "23:59, 1439", "NULL, 0", "830, 0"}, nullValues = "NULL")
        void minutes(String hhmm, int expected) {
            assertThat(TimeSupport.minutes(hhmm)).isEqualTo(expected);
        }

        @Test
        @DisplayName("seconds of day relative to the planning date; instants back from (date, time)")
        void secondsOfDayAndBack() {
            Instant eight = TimeSupport.at(date, "08:00");
            assertThat(eight).isEqualTo(Instant.parse("2026-11-27T07:00:00Z"));
            assertThat(TimeSupport.at(date, LocalTime.of(8, 0))).isEqualTo(eight);
            assertThat(TimeSupport.secondsOfDay(eight, date)).isEqualTo(8 * 3600);
            assertThat(TimeSupport.secondsOfDay(eight, date.plusDays(1))).isEqualTo(-16 * 3600);
            assertThat(TimeSupport.at(date, 8 * 3600.0)).isEqualTo(eight);
            assertThat(TimeSupport.dayMonth(date)).isEqualTo("27.11");
        }

        @Test
        @DisplayName("next workday skips the weekend")
        void nextWorkday() {
            assertThat(TimeSupport.nextWorkday(LocalDate.of(2026, 11, 26))).isEqualTo(date);           // Thu → Fri
            assertThat(TimeSupport.nextWorkday(date)).isEqualTo(LocalDate.of(2026, 11, 30));           // Fri → Mon
            assertThat(TimeSupport.nextWorkday(LocalDate.of(2026, 11, 28))).isEqualTo(LocalDate.of(2026, 11, 30));
        }
    }

    @Nested
    class JsonColumns {

        private final Json json = new Json(JsonMapper.builder().build());

        record Row(String name, int qty) {
        }

        @Test
        @DisplayName("blank or null columns read as null / empty lists; lists are mutable copies")
        void readsAndWrites() {
            assertThat(json.read(null, Row.class)).isNull();
            assertThat(json.read(" ", Row.class)).isNull();
            assertThat(json.read("", new TypeReference<List<Row>>() {
            })).isNull();
            assertThat(json.read("{\"name\":\"a\",\"qty\":2}", Row.class)).isEqualTo(new Row("a", 2));
            assertThat(json.read("[{\"name\":\"b\",\"qty\":1}]", new TypeReference<List<Row>>() {
            })).containsExactly(new Row("b", 1));
            List<String> strings = json.strings(null);
            strings.add("x");
            assertThat(strings).containsExactly("x");
            assertThat(json.strings("[\"a\",\"b\"]")).containsExactly("a", "b");
            UUID id = UUID.randomUUID();
            assertThat(json.uuids(json.write(List.of(id.toString())))).containsExactly(id);
            assertThat(json.write(Map.of("k", 1))).isEqualTo("{\"k\":1}");
            assertThat(json.tree("{\"a\":{\"b\":3}}").path("a").path("b").asInt()).isEqualTo(3);
            assertThat(json.convert(Map.of("name", "c", "qty", 5), Row.class)).isEqualTo(new Row("c", 5));
            assertThat(json.mapper()).isNotNull();
        }
    }

    @Nested
    class Sequences {

        private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
        private final NumberSequences sequences = new NumberSequences(jdbc);
        private final CarrierScope PLATFORM = new CarrierScope(
                UUID.fromString("00000000-0000-0000-0000-000000000001"), CarrierKind.PLATFORM, null, "system");

        @Test
        @DisplayName("next value from the upsert; first use starts right after the floor")
        void next() {
            when(jdbc.queryForObject(anyString(), eq(Long.class), eq("TR"), eq(421L))).thenReturn(433L);

            assertThat(sequences.next(PLATFORM, "TR", 420)).isEqualTo(433L);
            assertThat(sequences.nextGlobal("seal", 4_402_000)).isEqualTo(4_402_001L);   // no row returned → floor + 1
            verify(jdbc).queryForObject(anyString(), eq(Long.class), eq("seal"), eq(4_402_001L));
        }
    }

    @Test
    @DisplayName("error factory: 404 NOT_FOUND, 409 and 422 with the frontend codes")
    void errors() {
        assertThat(LogisticsErrors.notFound("Trip TR-1")).isInstanceOf(NotFoundException.class)
                .hasMessage("Trip TR-1 not found")
                .satisfies(e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(LogisticsErrors.conflict("PLANNING_RUN_EXISTS", "7")).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(e.getCode()).isEqualTo("PLANNING_RUN_EXISTS"));
        assertThat(LogisticsErrors.unprocessable("POOL_EMPTY", "2026-11-27")).isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        assertThat(Roles.LOGISTICS).contains("LOGISTICS_PLANNER");
    }
}
