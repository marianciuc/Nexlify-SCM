package com.marianciuc.nexifly.logistic.carrier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Review focus 1 (WS-6): the platform carrier id is a fallback that silently puts a partner's work on the platform's
 * fleet, so only the classes below may read it. Plain text scan of the main sources.
 */
class PlatformCarrierReadersTest {

    private static final Path MAIN = Path.of("src/main/java");

    /** Scope code; the platform quote and its shipments (the saga command names no carrier yet); configuration. */
    private static final Set<String> ALLOWED = Set.of("CarrierScopeResolver.java", "CarrierScope.java",
            "QuoteService.java", "PlanningRunService.java", "ShipmentService.java", "LogisticsConfig.java",
            "LogisticsProperties.java");

    /** Files where the platform scope is built without a request: the 15:00 job, risk refresh, saga, event envelope. */
    private static final Set<String> PLATFORM_SCOPE = Set.of("CarrierScope.java", "PlanningRunService.java",
            "OperationsService.java", "ShipmentService.java", "LogisticsEventPublisher.java");

    @Test
    @DisplayName("onlyAllowlistedClassesReadPlatformCarrier")
    void onlyAllowlistedClassesReadPlatformCarrier() {
        assertThat(filesWith(s -> s.contains("platformCarrierId()"))).isSubsetOf(ALLOWED);
        assertThat(filesWith(s -> s.contains("carrier-company-id"))).isSubsetOf(Set.of("LogisticsProperties.java"));
    }

    @Test
    @DisplayName("platformScopeIsBuiltOnlyInSystemWork")
    void platformScopeIsBuiltOnlyInSystemWork() {
        assertThat(filesWith(s -> s.contains("platformSystem("))).isEqualTo(new TreeSet<>(PLATFORM_SCOPE));
    }

    @Test
    @DisplayName("noWs6T3MarkersLeft")
    void noWs6T3MarkersLeft() {
        assertThat(filesWith(s -> s.contains("WS6-" + "T3"))).isEmpty();
    }

    private static Set<String> filesWith(Predicate<String> content) {
        try (Stream<Path> files = Files.walk(MAIN)) {
            List<Path> sources = files.filter(f -> f.toString().endsWith(".java")).toList();
            assertThat(sources).as("main sources found").hasSizeGreaterThan(50);
            Set<String> names = new TreeSet<>();
            for (Path f : sources) {
                if (content.test(Files.readString(f))) {
                    names.add(f.getFileName().toString());
                }
            }
            return names;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
