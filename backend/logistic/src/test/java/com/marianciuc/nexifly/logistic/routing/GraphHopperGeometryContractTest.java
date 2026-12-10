package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Display geometry is a separate {@code POST /route} ({@code calc_points=true}, encoded polyline). It does not use
 * the matrix cache and a failure does not open the matrix circuit.
 */
class GraphHopperGeometryContractTest {

    /** Google's documented polyline sample: (38.5, -120.2), (40.7, -120.95), (43.252, -126.453). */
    private static final String ENCODED = "_p~iF~ps|U_ulLnnqC_mqNvxq`@";

    private static final GeoPoint FROM = new GeoPoint(53.4129, 14.5869);
    private static final GeoPoint TO = new GeoPoint(53.5640, 14.8279);

    private WireMockServer gh;
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T08:00:00Z"));

    @BeforeEach
    void start() {
        gh = new WireMockServer(options().dynamicPort());
        gh.start();
        stubInfo("2026-11-25T21:22:46Z");
        stubRoute(200);
    }

    @AfterEach
    void stop() {
        gh.stop();
    }

    private void stubInfo(String dataDate) {
        gh.stubFor(get(urlEqualTo("/info")).willReturn(okJson("""
                {"bbox":[12.99,52.59,17.02,55.62],"profiles":[{"name":"car"},{"name":"truck"}],"version":"11.0",
                 "data_date":"%s"}""".formatted(dataDate))));
    }

    private void stubRoute(int status) {
        if (status == 200) {
            gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("""
                    {"paths":[{"distance":34512.7,"time":1741000,"points":"%s","points_encoded":true}]}"""
                    .formatted(ENCODED))));
        } else {
            gh.stubFor(post(urlEqualTo("/route")).willReturn(aResponse().withStatus(status)));
        }
    }

    private GraphHopperMatrixProvider provider() {
        return new GraphHopperMatrixProvider(new LogisticsProperties.GraphHopper(true, gh.baseUrl(), 2000, 4, 1000,
                Duration.ofHours(24), Duration.ofMinutes(10), Duration.ofSeconds(30)), null, clock);
    }

    @Test
    @DisplayName("geometry: calc_points=true, encoded polyline decoded, second call is cached")
    void decodesEncodedPolylineAndCachesIt() {
        GraphHopperMatrixProvider provider = provider();

        Optional<List<GeoPoint>> first = provider.geometry("truck", FROM, TO);
        Optional<List<GeoPoint>> second = provider.geometry("truck", FROM, TO);

        assertThat(first).isPresent();
        List<GeoPoint> points = first.orElseThrow();
        assertThat(points).hasSize(3);
        assertThat(points.get(0).lat()).isCloseTo(38.5, within(1e-5));
        assertThat(points.get(0).lng()).isCloseTo(-120.2, within(1e-5));
        assertThat(points.get(1).lat()).isCloseTo(40.7, within(1e-5));
        assertThat(points.get(1).lng()).isCloseTo(-120.95, within(1e-5));
        assertThat(points.get(2).lat()).isCloseTo(43.252, within(1e-5));
        assertThat(points.get(2).lng()).isCloseTo(-126.453, within(1e-5));
        assertThat(second).contains(points);
        assertThat(provider.geometryRequests()).isEqualTo(1);
        assertThat(provider.routeRequests()).isZero();
        gh.verify(1, postRequestedFor(urlEqualTo("/route")).withRequestBody(equalToJson("""
                {"points":[[14.5869,53.4129],[14.8279,53.564]],"profile":"truck","calc_points":true,
                 "instructions":false,"points_encoded":true}""", true, true)));
    }

    @Test
    @DisplayName("geometry cache misses when the graph version changes")
    void newGraphVersionRefetches() {
        GraphHopperMatrixProvider provider = provider();
        provider.geometry("car", FROM, TO);
        stubInfo("2026-12-02T21:00:00Z");
        clock.advance(Duration.ofMinutes(11));

        assertThat(provider.geometry("car", FROM, TO)).isPresent();
        assertThat(provider.geometryRequests()).isEqualTo(2);
    }

    @Test
    @DisplayName("geometry failure is a straight-line miss and does not open the matrix circuit")
    void failureDoesNotOpenTheMatrixCircuit() {
        gh.resetAll();
        stubInfo("2026-11-25T21:22:46Z");
        stubRoute(503);
        GraphHopperMatrixProvider provider = provider();
        RoutingService routing = new RoutingService(provider, new HaversineMatrixProvider(), clock,
                Duration.ofMinutes(5));
        GeoPoint[] far = {
                new GeoPoint(53, 14), new GeoPoint(54, 15), new GeoPoint(52, 16),
                new GeoPoint(51, 17), new GeoPoint(50, 18)
        };

        assertThat(routing.road("truck", far[0], far[1])).isEmpty();
        assertThat(routing.road("truck", far[0], far[2])).isEmpty();
        assertThat(routing.road("truck", far[0], far[3])).isEmpty();
        assertThat(routing.road("truck", far[0], far[4])).isEmpty();
        // Three legs fail (each retried once) and geometry pauses; the fourth leg is not requested.
        assertThat(provider.geometryRequests()).isEqualTo(6);

        DistanceMatrix matrix = routing.matrix("car", List.of(far[0], far[1]));
        assertThat(matrix.source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(provider.routeRequests()).isPositive();
        assertThat(provider.geometryRequests()).isEqualTo(6);

        clock.advance(Duration.ofSeconds(31));
        long geometryCalls = provider.geometryRequests();
        assertThat(routing.road("car", far[1], far[4])).isEmpty();
        assertThat(provider.geometryRequests()).isEqualTo(geometryCalls);
    }

    @Test
    void fallbackRoutingHasNoRoadGeometry() {
        assertThat(RoutingService.fallbackOnly().road("car", FROM, TO)).isEmpty();
    }
}
