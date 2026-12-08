package com.marianciuc.nexifly.logistic.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** The renamed component keeps binding from {@code logistics.carrier-company-id} (decision 2) and its env variable. */
class LogisticsPropertiesBindingTest {

    static final UUID DEFAULT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class);

    @EnableConfigurationProperties(LogisticsProperties.class)
    static class Config {
    }

    @Test
    void defaultsWithoutAnyProperty() {
        runner.run(ctx -> {
            LogisticsProperties p = ctx.getBean(LogisticsProperties.class);
            assertThat(p.platformCarrierId()).isEqualTo(DEFAULT);
            assertThat(p.partner().timeLimitS()).isEqualTo(10);
            assertThat(p.partner().maxPool()).isEqualTo(80);
            assertThat(p.partner().minRunInterval()).isEqualTo(Duration.ofMinutes(2));
            assertThat(p.partner().solverPermits()).isEqualTo(1);
            assertThat(p.partner().pricePerVehicle()).isEqualByComparingTo("39.00");
        });
    }

    @Test
    void propertyNameCarrierCompanyIdBindsToPlatformCarrierId() {
        runner.withPropertyValues("logistics.carrier-company-id=" + OTHER).run(ctx ->
                assertThat(ctx.getBean(LogisticsProperties.class).platformCarrierId()).isEqualTo(OTHER));
    }

    @Test
    void environmentVariableStyleBinds() {
        runner.withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("env", Map.of("LOGISTICS_CARRIER_COMPANY_ID", OTHER.toString()))))
                .run(ctx -> assertThat(ctx.getBean(LogisticsProperties.class).platformCarrierId()).isEqualTo(OTHER));
    }

    @Test
    void partnerOverridesBind() {
        runner.withPropertyValues("logistics.partner.time-limit-s=7", "logistics.partner.max-pool=40",
                "logistics.partner.min-run-interval=PT5M", "logistics.partner.solver-permits=2",
                "logistics.partner.price-per-vehicle=49.50").run(ctx -> {
            LogisticsProperties.Partner partner = ctx.getBean(LogisticsProperties.class).partner();
            assertThat(partner.timeLimitS()).isEqualTo(7);
            assertThat(partner.maxPool()).isEqualTo(40);
            assertThat(partner.minRunInterval()).isEqualTo(Duration.ofMinutes(5));
            assertThat(partner.solverPermits()).isEqualTo(2);
            assertThat(partner.pricePerVehicle()).isEqualTo(new BigDecimal("49.50"));
        });
    }
}
