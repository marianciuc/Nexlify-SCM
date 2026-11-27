package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract of the GraphHopper 11 client (vault 21 §3.3) against WireMock: {@code POST /route} with [lon, lat] points,
 * {@code calc_points=false}, metres + milliseconds in {@code paths[0]}; graph version from {@code GET /info}.
 * The same flows run against a real container in {@link GraphHopperContainerIT} (opt-in, {@code ghIntegrationTest}).
 */
class GraphHopperContractTest {

    private static final List<GeoPoint> POINTS = List.of(new GeoPoint(53.4129, 14.5869),
            new GeoPoint(53.5640, 14.8279), new GeoPoint(53.3367, 15.0499));

    private WireMockServer gh;
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-26T08:00:00Z"));

    @BeforeEach
    void start() {
        gh = new WireMockServer(options().dynamicPort());
        gh.start();
        stubInfo("2026-11-25T21:22:46Z");
        gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("""
                {"paths":[{"distance":34512.7,"time":1741000,"weight":2100.1}],"info":{"took":1}}""")));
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

    private GraphHopperMatrixProvider provider() {
        return new GraphHopperMatrixProvider(new LogisticsProperties.GraphHopper(true, gh.baseUrl(), 2000, 4, 1000,
                Duration.ofHours(24), Duration.ofMinutes(10), Duration.ofSeconds(30)), null, clock);
    }

    @Test
    @DisplayName("IT-GH-01 (contract): one /route per cell, [lon,lat] order, calc_points=false, m + ms parsed")
    void routeRequestContract() {
        DistanceMatrix m = provider().matrix("truck", POINTS);

        assertThat(m.source()).isEqualTo(MatrixSource.GRAPHHOPPER);
        assertThat(m.distanceM()[0][1]).isEqualTo(34512.7);
        assertThat(m.durationS()[0][1]).isEqualTo(1741.0);
        assertThat(m.distanceM()[1][1]).isZero();
        gh.verify(6, postRequestedFor(urlEqualTo("/route"))
                .withRequestBody(matchingJsonPath("$.profile", equalTo("truck")))
                .withRequestBody(matchingJsonPath("$.calc_points", equalTo("false")))
                .withRequestBody(matchingJsonPath("$.instructions", equalTo("false"))));
        gh.verify(1, postRequestedFor(urlEqualTo("/route")).withRequestBody(equalToJson("""
                {"points":[[14.5869,53.4129],[14.8279,53.564]]}""", false, true)));
    }

    @Test
    @DisplayName("IT-GH-03: repeated matrix on the same locations does not call GraphHopper; new osm_version does")
    void cacheHitsUntilGraphVersionChanges() {
        GraphHopperMatrixProvider provider = provider();
        provider.matrix("car", POINTS);
        assertThat(provider.routeRequests()).isEqualTo(6);

        provider.matrix("car", POINTS);
        provider.matrix("car", List.of(POINTS.get(0), POINTS.get(1)));
        assertThat(provider.routeRequests()).isEqualTo(6);
        gh.verify(1, getRequestedFor(urlEqualTo("/info")));

        provider.matrix("truck", POINTS);                       // other profile = other key
        assertThat(provider.routeRequests()).isEqualTo(12);

        stubInfo("2026-12-02T21:00:00Z");                       // re-import with a newer extract
        clock.advance(Duration.ofMinutes(11));                  // > infoRefresh
        provider.matrix("car", POINTS);
        assertThat(provider.routeRequests()).isEqualTo(18);
    }

    @Test
    @DisplayName("IT-GH-02: GraphHopper failing → FALLBACK matrix; circuit open → no further calls")
    void failureFallsBackAndOpensCircuit() {
        gh.stubFor(post(urlEqualTo("/route")).willReturn(aResponse().withStatus(503)));
        RoutingService routing = new RoutingService(provider(), new HaversineMatrixProvider(), clock,
                Duration.ofSeconds(30));

        DistanceMatrix first = routing.matrix("car", POINTS);
        int calls = gh.findAll(postRequestedFor(urlEqualTo("/route"))).size();
        DistanceMatrix second = routing.matrix("car", POINTS);

        assertThat(first.source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(second.source()).isEqualTo(MatrixSource.FALLBACK);
        assertThat(calls).isPositive();
        assertThat(gh.findAll(postRequestedFor(urlEqualTo("/route")))).hasSize(calls);

        gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("""
                {"paths":[{"distance":1000,"time":60000}]}""")));
        clock.advance(Duration.ofSeconds(31));                  // circuit half-open again
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.GRAPHHOPPER);
    }

    @Test
    @DisplayName("IT-GH-02: point outside the extract (400) → FALLBACK for that matrix only, circuit stays closed")
    void pointOutsideExtractDoesNotOpenCircuit() {
        gh.stubFor(post(urlEqualTo("/route")).willReturn(aResponse().withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"message\":\"Cannot find point 0: 52.2297,21.0122\"}")));
        RoutingService routing = new RoutingService(provider(), new HaversineMatrixProvider(), clock,
                Duration.ofSeconds(30));
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);

        gh.stubFor(post(urlEqualTo("/route")).willReturn(okJson("{\"paths\":[{\"distance\":1000,\"time\":60000}]}")));
        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.GRAPHHOPPER);
    }

    @Test
    @DisplayName("IT-GH-02: GraphHopper not reachable at all → FALLBACK")
    void unreachableFallsBack() {
        GraphHopperMatrixProvider provider = provider();
        gh.stop();
        RoutingService routing = new RoutingService(provider, new HaversineMatrixProvider(), clock,
                Duration.ofSeconds(30));

        assertThat(routing.matrix("car", POINTS).source()).isEqualTo(MatrixSource.FALLBACK);
    }
}
