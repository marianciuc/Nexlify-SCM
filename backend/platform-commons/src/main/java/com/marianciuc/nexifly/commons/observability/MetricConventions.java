package com.marianciuc.nexifly.commons.observability;

import java.time.Duration;
import java.util.Set;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;

/**
 * Metric conventions of note 20 §2–§3. Cardinality rule: no tag carries an order, company, tenant, user, event or
 * correlation id; {@code uri} is the route template (Spring MVC) and is capped per meter.
 */
public final class MetricConventions {

    /** Tag keys that would explode cardinality (and leak tenants); dropped from every meter. */
    public static final Set<String> FORBIDDEN_TAG_KEYS = Set.of("companyId", "company_id", "company", "tenantId",
            "tenant_id", "tenant", "userId", "user_id", "user", "orderId", "order_id", "eventId", "event_id",
            "correlationId", "correlation_id", "email");

    static final int MAX_URI_TAGS = 300;

    private MetricConventions() {
    }

    public static MeterFilter dropHighCardinalityTags() {
        return MeterFilter.ignoreTags(FORBIDDEN_TAG_KEYS.toArray(String[]::new));
    }

    /** Beyond {@value #MAX_URI_TAGS} distinct {@code uri} values (e.g. unmatched paths) new series are denied. */
    public static MeterFilter capUriTag() {
        return MeterFilter.maximumAllowableTags("http.server.requests", "uri", MAX_URI_TAGS, MeterFilter.deny());
    }

    /** {@code http_server_requests_seconds_bucket} for p95 by service (dashboard «Платформа», alert A2) + SLOs. */
    public static MeterFilter httpServerHistogram() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (!"http.server.requests".equals(id.getName())) {
                    return config;
                }
                return DistributionStatisticConfig.builder()
                        .percentilesHistogram(true)
                        .serviceLevelObjectives(nanos(100), nanos(300), nanos(800), nanos(2000))
                        .minimumExpectedValue((double) Duration.ofMillis(5).toNanos())
                        .maximumExpectedValue((double) Duration.ofSeconds(30).toNanos())
                        .build()
                        .merge(config);
            }
        };
    }

    public static MeterFilter commonTags(String service, String pod) {
        return MeterFilter.commonTags(java.util.List.of(Tag.of("service", service), Tag.of("pod", pod)));
    }

    private static double nanos(long millis) {
        return Duration.ofMillis(millis).toNanos();
    }
}
