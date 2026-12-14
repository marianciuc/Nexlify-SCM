package com.marianciuc.nexifly.commons.test;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Test-only: a {@link JwtDecoder} for the {@link TestJwts} key, contributed by the commons test fixtures. Active only
 * when the fixtures are on the classpath (never in a service jar) and {@code nexlify.security.jwt.jwk-set-uri} is
 * not configured (a test that points at a real/stub JWKS gets the production decoder).
 */
@AutoConfiguration(before = NexlifyJwtAutoConfiguration.class)
@Conditional(TestJwtDecoderAutoConfiguration.NoJwkSetUri.class)
public class TestJwtDecoderAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtDecoder nexlifyTestJwtDecoder() {
        return TestJwts.decoder();
    }

    static class NoJwkSetUri implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !context.getEnvironment().containsProperty(JwtSecurityProperties.JWK_SET_URI_PROPERTY);
        }
    }
}
