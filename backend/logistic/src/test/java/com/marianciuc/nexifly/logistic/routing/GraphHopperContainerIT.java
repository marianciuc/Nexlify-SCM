package com.marianciuc.nexifly.logistic.routing;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * IT-GH-01 / IT-GH-03 against a real GraphHopper 11 container (vault 21 §12), started from the same bootstrap and
 * config as compose and k8s ({@code k8s/base/infra/graphhopper}). Opt-in ({@code ./gradlew ghIntegrationTest}):
 * the first run downloads the release JAR (~47 MB) and the Zachodniopomorskie extract (~100 MB, GH_REGIONS) and imports the graph
 * (~1 min); JAR, PBF and graph are kept in {@code ~/.cache/nexlify-graphhopper}, so later runs start in seconds.
 */
@Tag("graphhopper")
class GraphHopperContainerIT {

    // depot Szczecin, Goleniów, Stargard (inside the extract's bbox)
    private static final List<GeoPoint> POINTS = List.of(new GeoPoint(53.4129, 14.5869),
            new GeoPoint(53.5640, 14.8279), new GeoPoint(53.3367, 15.0499));

    @SuppressWarnings("resource")
    private static final GenericContainer<?> GH = new GenericContainer<>("eclipse-temurin:21-jre-noble")
            .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("sh", "/config/start.sh"))
            .withFileSystemBind(configDir(), "/config", BindMode.READ_ONLY)
            .withFileSystemBind(cacheDir(), "/data", BindMode.READ_WRITE)
            .withEnv("JAVA_OPTS", "-Xms512m -Xmx1536m")
            .withEnv("GH_REGIONS", "zachodniopomorskie")       // one voivodeship keeps the IT small
            .withExposedPorts(8989)
            .waitingFor(Wait.forHttp("/health").forPort(8989).withStartupTimeout(Duration.ofMinutes(15)));

    private static String configDir() {
        return System.getProperty("gh.config.dir",
                Path.of("../../k8s/base/infra/graphhopper").toAbsolutePath().normalize().toString());
    }

    private static String cacheDir() {
        File dir = new File(System.getProperty("user.home"), ".cache/nexlify-graphhopper");
        dir.mkdirs();
        return dir.getAbsolutePath();
    }

    private static String baseUrl;

    @BeforeAll
    static void start() {
        GH.start();
        baseUrl = "http://" + GH.getHost() + ":" + GH.getMappedPort(8989);
    }

    @AfterAll
    static void stop() {
        GH.stop();
    }

    private static GraphHopperMatrixProvider provider() {
        return new GraphHopperMatrixProvider(new LogisticsProperties.GraphHopper(true, baseUrl, 5000, 4, 1000,
                Duration.ofHours(24), Duration.ofMinutes(10), Duration.ofSeconds(30)), null, Clock.systemUTC());
    }

    @Test
    @DisplayName("IT-GH-04 (container smoke): /health OK, /info lists car and truck")
    void healthAndInfo() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String health = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/health")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        String info = http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/info")).build(),
                HttpResponse.BodyHandlers.ofString()).body();

        assertThat(health).contains("OK");
        assertThat(info).contains("\"car\"").contains("\"truck\"").contains("bbox");
        String version = provider().osmVersion();                         // cache key = import date of this graph
        assertThat(version).isNotEqualTo("unknown").doesNotStartWith("1970");
        assertThat(info).contains("\"import_date\":\"" + version + "\"");
    }

    @Test
    @DisplayName("IT-GH-01: real road matrix for car and truck; road distance > great circle")
    void realMatrixForBothProfiles() {
        GraphHopperMatrixProvider provider = provider();
        for (String profile : List.of("car", "truck")) {
            DistanceMatrix m = provider.matrix(profile, POINTS);

            assertThat(m.source()).isEqualTo(MatrixSource.GRAPHHOPPER);
            for (int i = 0; i < POINTS.size(); i++) {
                for (int j = 0; j < POINTS.size(); j++) {
                    if (i != j) {
                        assertThat(m.distanceM()[i][j]).isGreaterThan(GeoPoint.haversineMeters(POINTS.get(i), POINTS.get(j)));
                        assertThat(m.durationS()[i][j]).isPositive();
                    }
                }
            }
        }
        DistanceMatrix car = provider.matrix("car", POINTS);
        DistanceMatrix truck = provider.matrix("truck", POINTS);
        assertThat(truck.durationS()[0][1]).isGreaterThan(car.durationS()[0][1]);   // truck limited to 0.9 · car speed
    }

    @Test
    @DisplayName("IT-GH-03: second matrix on the same locations is served from the cache")
    void secondMatrixFromCache() {
        GraphHopperMatrixProvider provider = provider();
        provider.matrix("car", POINTS);
        long first = provider.routeRequests();
        provider.matrix("car", POINTS);

        assertThat(first).isEqualTo(6);
        assertThat(provider.routeRequests()).isEqualTo(first);
    }
}
