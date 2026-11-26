package com.marianciuc.nexifly.commons.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.marianciuc.nexifly.commons.security.GatewayHeadersAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

/** Fail-closed startup of the gateway identity filter (no Spring Boot test bootstrapper involved here). */
@ExtendWith(OutputCaptureExtension.class)
class NexlifySecurityAutoConfigurationTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NexlifyTimeAutoConfiguration.class,
                    NexlifySecurityAutoConfiguration.class));

    @Test
    void missingSecretWithoutOptOutFailsStartup() {
        runner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("nexlify.security.internal-secret")
                    .hasMessageContaining("nexlify.security.allow-insecure-dev");
        });
    }

    @Test
    void explicitOptOutFalseStillFails() {
        runner.withPropertyValues("nexlify.security.allow-insecure-dev=false")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void optOutTrustsHeadersAndWarnsOnce(CapturedOutput output) {
        runner.withPropertyValues("nexlify.security.allow-insecure-dev=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(GatewayHeadersAuthenticationFilter.class).isInsecure()).isTrue();
        });
        assertThat(output.getAll()).containsOnlyOnce("INSECURE");
    }

    @Test
    void secretSelectsSignedModeEvenWithOptOut() {
        runner.withPropertyValues("nexlify.security.internal-secret=s3cret", "nexlify.security.allow-insecure-dev=true")
                .run(context -> assertThat(context.getBean(GatewayHeadersAuthenticationFilter.class).isInsecure())
                        .isFalse());
    }

    @Test
    void envFallbackSecretIsUsed() {
        runner.withPropertyValues("NEXLIFY_INTERNAL_SECRET=from-env")
                .run(context -> assertThat(context.getBean(GatewayHeadersAuthenticationFilter.class).isInsecure())
                        .isFalse());
    }

    @Test
    void postProcessorEnablesOptOutOnlyForLocalTestOrBootTests() {
        InsecureDevEnvironmentPostProcessor epp = new InsecureDevEnvironmentPostProcessor();

        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        epp.postProcessEnvironment(prod, null);
        assertThat(prod.getProperty("nexlify.security.allow-insecure-dev")).isNull();

        MockEnvironment local = new MockEnvironment();
        local.setActiveProfiles("local");
        epp.postProcessEnvironment(local, null);
        assertThat(local.getProperty("nexlify.security.allow-insecure-dev")).isEqualTo("true");

        MockEnvironment bootTest = new MockEnvironment()
                .withProperty("org.springframework.boot.test.context.SpringBootTestContextBootstrapper", "true");
        epp.postProcessEnvironment(bootTest, null);
        assertThat(bootTest.getProperty("nexlify.security.allow-insecure-dev")).isEqualTo("true");

        MockEnvironment sliceTest = new MockEnvironment()
                .withProperty("org.springframework.boot.webmvc.test.autoconfigure.WebMvcTestContextBootstrapper", "true");
        epp.postProcessEnvironment(sliceTest, null);
        assertThat(sliceTest.getProperty("nexlify.security.allow-insecure-dev")).isEqualTo("true");

        MockEnvironment explicit = new MockEnvironment().withProperty("nexlify.security.allow-insecure-dev", "false");
        explicit.setActiveProfiles("test");
        epp.postProcessEnvironment(explicit, null);
        assertThat(explicit.getProperty("nexlify.security.allow-insecure-dev")).isEqualTo("false");
    }
}
