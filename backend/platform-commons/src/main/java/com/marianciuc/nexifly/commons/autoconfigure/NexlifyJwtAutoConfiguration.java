package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Duration;

import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

/**
 * The {@link JwtDecoder} every service verifies Keycloak access tokens with (ADR-005): signature via the realm JWKS
 * ({@code nexlify.security.jwt.jwk-set-uri}, fetched lazily and cached), {@code exp}/{@code nbf} and
 * {@code iss == nexlify.security.jwt.issuer}. Independent of the web stack, so non-HTTP entry points (STOMP CONNECT
 * in notification) use the same decoder. A service-defined {@code JwtDecoder} wins; the commons test fixtures
 * contribute one for the test key.
 */
@AutoConfiguration
@ConditionalOnClass(NimbusJwtDecoder.class)
@ConditionalOnBooleanProperty(name = "nexlify.security.enabled", matchIfMissing = true)
@EnableConfigurationProperties(JwtSecurityProperties.class)
public class NexlifyJwtAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NexlifyJwtAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public JwtDecoder nexlifyJwtDecoder(JwtSecurityProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri())
                .restOperations(new RestTemplate(factory))
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.issuer()));
        log.info("Nexlify resource server: JWKS {}, issuer {}", properties.jwkSetUri(), properties.issuer());
        return decoder;
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtCurrentUserConverter nexlifyJwtCurrentUserConverter() {
        return new JwtCurrentUserConverter();
    }
}
