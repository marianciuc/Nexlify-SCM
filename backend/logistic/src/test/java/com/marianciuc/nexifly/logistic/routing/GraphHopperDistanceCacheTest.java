package com.marianciuc.nexifly.logistic.routing;

import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Persistent level L2 ({@code distance_cache}) of the GraphHopper matrix (vault 21 §3.4) and the graph version of the
 * cache key: stored cells are not routed again, new cells are written back, database failures only cost a re-route.
 * GraphHopper is WireMock (same stubs as {@link GraphHopperContractTest}), the database a mocked JdbcTemplate.
 */
class GraphHopperDistanceCacheTest {

    private static final GeoPoint A = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint B = new GeoPoint(53.5640, 14.8279);
    private static final String VERSION = "2026-11-25T21:22:46Z";

    private WireMockServer gh;
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final List<Object[]> queries = new ArrayList<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T08:00:00Z"));

    @BeforeEach
    void start() {
        gh = new WireMockServer(options().dynamicPort());
        gh.start();
        info("{\"data_date\":\"" + VERSION + "\"}");
        gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("{\"paths\":[{\"distance\":34512.7,\"time\":1741000}]}")));
    }

    @AfterEach
    void stop() {
        gh.stop();
    }

    private void info(String body) {
        gh.stubFor(get(urlEqualTo("/info")).willReturn(okJson(body)));
    }

    private GraphHopperMatrixProvider provider(JdbcTemplate db) {
        return new GraphHopperMatrixProvider(new LogisticsProperties.GraphHopper(true, gh.baseUrl(), 2000, 2, 100,
                Duration.ofHours(1), Duration.ofMinutes(10), Duration.ofSeconds(30)), db, clock);
    }

    private static String cell(GeoPoint p) {
        return Geohash.encode(p.lat(), p.lng(), GraphHopperMatrixProvider.CELL_PRECISION);
    }

    /** distance_cache rows {from, to, distance, duration} returned by the SELECT. */
    private void stored(Object[]... rows) {
        doAnswer(inv -> {
            queries.add(inv.getRawArguments());
            RowCallbackHandler handler = inv.getArgument(1);
            for (Object[] row : rows) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getString(1)).thenReturn((String) row[0]);
                when(rs.getString(2)).thenReturn((String) row[1]);
                when(rs.getDouble(3)).thenReturn((Double) row[2]);
                when(rs.getDouble(4)).thenReturn((Double) row[3]);
                handler.processRow(rs);
            }
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
    }

    @Test
    @DisplayName("all cells in distance_cache: no /route call, the cells are promoted to L1")
    void storedCellsAreNotRouted() {
        stored(new Object[]{cell(A), cell(B), 1000.0, 60.0}, new Object[]{cell(B), cell(A), 1100.0, 66.0});
        GraphHopperMatrixProvider provider = provider(jdbc);

        DistanceMatrix m = provider.matrix("car", List.of(A, B));

        assertThat(m.source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(m.distanceM()[0][1]).isEqualTo(1000.0);
        assertThat(m.durationS()[1][0]).isEqualTo(66.0);
        assertThat(provider.routeRequests()).isZero();
        gh.verify(0, postRequestedFor(urlEqualTo("/route")));
        verify(jdbc, never()).batchUpdate(anyString(), anyList());

        provider.matrix("car", List.of(A, B));                          // L1 now: the database is not asked again
        verify(jdbc, times(1)).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
    }

    @Test
    @DisplayName("SELECT is keyed by (profile, osm_version, from cells, to cells); missing cells routed and stored")
    @SuppressWarnings("unchecked")
    void missingCellsAreRoutedAndStored() {
        stored(new Object[]{cell(A), cell(B), 1000.0, 60.0});
        GraphHopperMatrixProvider provider = provider(jdbc);

        DistanceMatrix m = provider.matrix("truck", List.of(A, B));

        assertThat(m.distanceM()[0][1]).isEqualTo(1000.0);
        assertThat(m.distanceM()[1][0]).isEqualTo(34512.7);
        assertThat(m.durationS()[1][0]).isEqualTo(1741.0);
        assertThat(provider.routeRequests()).isEqualTo(1);
        assertThat(queries).singleElement().satisfies(q -> {
            assertThat((String) q[0]).contains("FROM distance_cache").contains("from_cell IN (?,?)")
                    .contains("to_cell IN (?,?)");
            assertThat((Object[]) q[2]).containsExactly("truck", VERSION, cell(A), cell(B), cell(B), cell(A));
        });
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(anyString(), rows.capture());
        assertThat(rows.getValue()).singleElement().satisfies(r ->
                assertThat(r).containsExactly("truck", cell(B), cell(A), 34512.7, 1741.0, VERSION));
    }

    @Test
    @DisplayName("database down: read and write failures are logged, the matrix still comes from GraphHopper")
    void databaseFailuresDoNotBreakTheMatrix() {
        doThrow(new DataAccessResourceFailureException("db down")).when(jdbc)
                .query(anyString(), any(RowCallbackHandler.class), any(Object[].class));
        when(jdbc.batchUpdate(anyString(), anyList())).thenThrow(new DataAccessResourceFailureException("db down"));

        DistanceMatrix m = provider(jdbc).matrix("car", List.of(A, B));

        assertThat(m.source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(m.distanceM()[0][1]).isEqualTo(34512.7);
        gh.verify(2, postRequestedFor(urlEqualTo("/route")));
    }

    @Test
    @DisplayName("graph re-import with the epoch data_date (osmium merge drops the timestamp) invalidates the cache")
    void reimportWithEpochDataDateChangesTheVersion() {
        info("{\"import_date\":\"2026-11-28T01:00:48Z\",\"data_date\":\"1970-01-01T00:00:00Z\"}");
        GraphHopperMatrixProvider provider = provider(null);
        provider.matrix("car", List.of(A, B));
        assertThat(provider.osmVersion()).isEqualTo("2026-11-28T01:00:48Z");
        assertThat(provider.routeRequests()).isEqualTo(2);

        info("{\"import_date\":\"2026-12-15T09:00:00Z\",\"data_date\":\"1970-01-01T00:00:00Z\"}");
        clock.advance(Duration.ofMinutes(10));
        provider.matrix("car", List.of(A, B));

        assertThat(provider.osmVersion()).isEqualTo("2026-12-15T09:00:00Z");
        assertThat(provider.routeRequests()).isEqualTo(4);
    }

    @Test
    @DisplayName("without import_date the epoch data_date is not a version")
    void epochDataDateIsIgnored() {
        info("{\"data_date\":\"1970-01-01T00:00:00Z\"}");
        assertThat(provider(null).osmVersion()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("graph version: import_date, else data_date, else build_date, else 'unknown'; re-read only after infoRefresh")
    void graphVersion() {
        info("{\"build_date\":\"2026-11-20T10:00:00Z\"}");
        GraphHopperMatrixProvider provider = provider(null);
        assertThat(provider.osmVersion()).isEqualTo("2026-11-20T10:00:00Z");

        info("{\"version\":\"11.0\"}");
        assertThat(provider.osmVersion()).isEqualTo("2026-11-20T10:00:00Z");   // cached for infoRefresh
        provider.l1().put(new MatrixCellCache.Key("car", cell(A), cell(B), "2026-11-20T10:00:00Z"),
                new MatrixCellCache.Cell(1, 1));
        clock.advance(Duration.ofMinutes(10));
        assertThat(provider.osmVersion()).isEqualTo("unknown");
        assertThat(provider.l1().size()).isZero();
    }

    @Test
    @DisplayName("a 200 answer without a path fails the whole matrix (after one retry per cell)")
    void noPathFails() {
        gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("{\"paths\":[]}")));
        GraphHopperMatrixProvider provider = provider(null);

        assertThatThrownBy(() -> provider.matrix("car", List.of(A, B)))
                .isInstanceOf(IllegalStateException.class).hasMessage("GraphHopper returned no path");
        assertThat(provider.routeRequests()).isEqualTo(4);
    }
}
