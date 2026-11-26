package com.marianciuc.nexifly.commons.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** JwtDecoder selection: production decoder from {@code nexlify.security.jwt.*}, test decoder from the fixtures. */
class NexlifySecurityAutoConfigurationTest {

    private final ApplicationContextRunner production = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NexlifyJwtAutoConfiguration.class));

    private final ApplicationContextRunner withFixtures = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TestJwtDecoderAutoConfiguration.class,
                    NexlifyJwtAutoConfiguration.class));

    @Test
    void productionDefaultsPointAtTheDevKeycloak() {
        production.run(context -> {
            assertThat(context).hasSingleBean(JwtDecoder.class).hasSingleBean(JwtCurrentUserConverter.class);
            JwtSecurityProperties props = context.getBean(JwtSecurityProperties.class);
            assertThat(props.jwkSetUri()).isEqualTo("http://localhost:9090/realms/nexlify/protocol/openid-connect/certs");
            assertThat(props.issuer()).isEqualTo("http://localhost:9090/realms/nexlify");
        });
    }

    @Test
    void propertiesOverrideJwksAndIssuer() {
        production.withPropertyValues("nexlify.security.jwt.jwk-set-uri=http://keycloak:8080/realms/nexlify/protocol/openid-connect/certs",
                        "nexlify.security.jwt.issuer=http://auth.nexlify.localhost/realms/nexlify")
                .run(context -> {
                    JwtSecurityProperties props = context.getBean(JwtSecurityProperties.class);
                    assertThat(props.jwkSetUri()).startsWith("http://keycloak:8080/");
                    assertThat(props.issuer()).isEqualTo("http://auth.nexlify.localhost/realms/nexlify");
                    assertThat(context.getBean(JwtDecoder.class)).isInstanceOf(NimbusJwtDecoder.class);
                });
    }

    @Test
    void productionDecoderRejectsTestTokens() {
        // JWKS unreachable / other key: a test token is never accepted by the production decoder.
        production.withPropertyValues("nexlify.security.jwt.jwk-set-uri=http://127.0.0.1:1/certs")
                .run(context -> assertThatThrownBy(() -> context.getBean(JwtDecoder.class)
                        .decode(TestJwts.builder().build())).isInstanceOf(JwtException.class));
    }

    @Test
    void fixturesProvideTheTestDecoderWhenNoJwksIsConfigured() {
        withFixtures.run(context -> {
            assertThat(context).hasSingleBean(JwtDecoder.class).hasBean("nexlifyTestJwtDecoder");
            assertThat(context.getBean(JwtDecoder.class).decode(TestJwts.builder().build()).getIssuer())
                    .hasToString(TestJwts.ISSUER);
        });
    }

    @Test
    void configuredJwksDisablesTheTestDecoder() {
        withFixtures.withPropertyValues("nexlify.security.jwt.jwk-set-uri=http://127.0.0.1:1/certs")
                .run(context -> assertThat(context).hasSingleBean(JwtDecoder.class)
                        .doesNotHaveBean("nexlifyTestJwtDecoder"));
    }

    @Test
    void securityCanBeSwitchedOff() {
        production.withPropertyValues("nexlify.security.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(JwtDecoder.class));
    }
}
