package com.marianciuc.nexifly.billing.ksef;

import java.time.Clock;
import java.util.Locale;

import com.marianciuc.nexifly.billing.ksef.http.HttpKsefGateway;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Chooses the {@link KsefGateway} by {@code billing.ksef.mode}: {@code fake} → {@link FakeKsefGateway} (only with
 * {@code allow-fake}, enforced by {@link KsefProperties}), {@code test} → {@link HttpKsefGateway} on the configured
 * TEST base URL ({@code auth: own} in the findings: the own XAdES signer, no SDK), {@code off} → no gateway at all;
 * callers check the mode first. Lives in {@code ksef}: a {@code config → ksef} edge would close a package cycle.
 */
@Slf4j
@Configuration
public class KsefGatewayConfig {

    @Bean
    @Conditional(FakeMode.class)
    public KsefGateway fakeKsefGateway(KsefProperties properties, Clock clock) {
        log.warn("KSeF gateway: FAKE (in-process, nothing is sent to KSeF)");
        return new FakeKsefGateway(clock);
    }

    @Bean
    @Conditional(TestMode.class)
    public KsefGateway httpKsefGateway(KsefProperties properties, Clock clock) {
        log.info("KSeF gateway: TEST environment at {}", properties.baseUrl());
        return new HttpKsefGateway(properties.baseUrl(), clock);
    }

    /** The mode as {@link KsefProperties} normalises it (trimmed, lower case, default {@code off}). */
    static String mode(ConditionContext context) {
        String mode = context.getEnvironment().getProperty("billing.ksef.mode");
        return mode == null || mode.isBlank() ? KsefProperties.MODE_OFF : mode.trim().toLowerCase(Locale.ROOT);
    }

    static final class FakeMode implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return KsefProperties.MODE_FAKE.equals(mode(context));
        }
    }

    static final class TestMode implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return KsefProperties.MODE_TEST.equals(mode(context));
        }
    }
}
