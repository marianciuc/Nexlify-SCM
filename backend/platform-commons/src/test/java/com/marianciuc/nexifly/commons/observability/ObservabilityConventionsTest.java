package com.marianciuc.nexifly.commons.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ObservabilityConventionsTest {

    @Test
    void prometheusIsAddedToTheServiceExposureAndCorrelationIdToTheLogPattern() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addLast(new MapPropertySource("app",
                Map.of("management.endpoints.web.exposure.include", "health,info,metrics")));
        new NexlifyObservabilityEnvironmentPostProcessor().postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getProperty("management.endpoints.web.exposure.include")).isEqualTo("health,info,metrics,prometheus");
        assertThat(env.getProperty("logging.pattern.correlation")).isEqualTo("[%X{correlationId:-}] ");
    }

    @Test
    void wildcardExposureAndOptOutAreLeftAlone() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addLast(new MapPropertySource("app",
                Map.of("management.endpoints.web.exposure.include", "*", "logging.pattern.correlation", "x")));
        new NexlifyObservabilityEnvironmentPostProcessor().postProcessEnvironment(env, new SpringApplication());
        assertThat(env.getPropertySources().contains(NexlifyObservabilityEnvironmentPostProcessor.SOURCE)).isFalse();

        StandardEnvironment off = new StandardEnvironment();
        off.getPropertySources().addLast(new MapPropertySource("app", Map.of("nexlify.observability.enabled", "false")));
        new NexlifyObservabilityEnvironmentPostProcessor().postProcessEnvironment(off, new SpringApplication());
        assertThat(off.getProperty("management.endpoints.web.exposure.include")).isNull();
    }

    @Test
    void tenantAndEntityIdsNeverBecomeTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(MetricConventions.dropHighCardinalityTags())
                .meterFilter(MetricConventions.commonTags("orders", "orders-0"));
        registry.counter("checkout.total", "companyId", "c-1", "userId", "u-1", "orderId", "o-1", "result", "ok")
                .increment();
        var tags = registry.get("checkout.total").counter().getId().getTags();
        assertThat(tags).extracting(t -> t.getKey()).containsExactlyInAnyOrder("result", "service", "pod");
    }

    @Test
    void httpServerRequestsGetABucketHistogramWithSlos() {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        registry.config().meterFilter(MetricConventions.httpServerHistogram());
        Timer.builder("http.server.requests").tag("uri", "/api/v1/orders/{id}").register(registry)
                .record(Duration.ofMillis(120));
        String scrape = registry.scrape();
        assertThat(scrape).contains("http_server_requests_seconds_bucket{uri=\"/api/v1/orders/{id}\",le=\"0.3\"} 1");
    }

    @Test
    void messagingMetricsUseBoundedTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MessagingMetrics metrics = MessagingMetrics.of(registry);
        metrics.registerDltTopic("order-events");
        metrics.deadLettered("order-events");
        metrics.consumed("notification", "duplicate");
        metrics.outboxPublishError(true);
        assertThat(registry.get("dlt.messages").tag("topic", "order-events").counter().count()).isEqualTo(1);
        assertThat(registry.get("idempotent.duplicates").tag("consumer", "notification").counter().count()).isEqualTo(1);
        assertThat(registry.get("outbox.failed").counter().count()).isEqualTo(1);
        assertThat(MessagingMetrics.of(null)).isSameAs(MessagingMetrics.NOOP);
    }
}
