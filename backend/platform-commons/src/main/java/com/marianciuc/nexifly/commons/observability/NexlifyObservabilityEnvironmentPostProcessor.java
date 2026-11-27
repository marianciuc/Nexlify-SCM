package com.marianciuc.nexifly.commons.observability;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Environment defaults of the observability convention (ADR-021, note 20 §2):
 * <ul>
 *   <li>{@code prometheus} is added to {@code management.endpoints.web.exposure.include} (services list
 *       {@code health,info,metrics}); the scrape is reachable only inside the cluster — the gateway denies
 *       {@code /actuator/**} except health (ADR-005 p7) and NetworkPolicy {@code allow-prometheus-scrape} admits the
 *       Prometheus pod;</li>
 *   <li>{@code logging.pattern.correlation} prints the MDC {@code correlationId} in every log line, unless the
 *       service sets its own.</li>
 * </ul>
 * Runs after the config data is loaded; {@code nexlify.observability.enabled=false} turns it off.
 */
public class NexlifyObservabilityEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String EXPOSURE = "management.endpoints.web.exposure.include";
    static final String CORRELATION_PATTERN = "logging.pattern.correlation";
    static final String SOURCE = "nexlifyObservability";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getProperty("nexlify.observability.enabled", Boolean.class, true)) {
            return;
        }
        Map<String, Object> overrides = new LinkedHashMap<>();
        String exposure = environment.getProperty(EXPOSURE);
        if (exposure != null && !exposure.isBlank()) {
            boolean covered = Arrays.stream(exposure.split(",")).map(String::trim)
                    .anyMatch(e -> e.equals("*") || e.equals("prometheus"));
            if (!covered) {
                overrides.put(EXPOSURE, exposure + ",prometheus");
            }
        } else {
            overrides.put(EXPOSURE, "health,info,metrics,prometheus");
        }
        if (environment.getProperty(CORRELATION_PATTERN) == null) {
            overrides.put(CORRELATION_PATTERN, "[%X{correlationId:-}] ");
        }
        if (!overrides.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource(SOURCE, overrides));
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
