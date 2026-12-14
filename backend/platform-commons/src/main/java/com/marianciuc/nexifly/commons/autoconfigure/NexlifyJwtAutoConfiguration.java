package com.marianciuc.nexifly.commons.autoconfigure;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import com.marianciuc.nexifly.commons.security.IssuerRoutingJwtDecoder;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.JwtSecurityProperties;
import com.marianciuc.nexifly.commons.security.NexlifyClaims;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.proc.SingleKeyJWSKeySelector;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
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
        if (properties.apiKeyPublicKey() == null) {
            return decoder;
        }
        // WS-0b: this service also accepts the gateway's short-lived API-key JWTs (second trusted issuer, own key)
        log.info("Nexlify resource server: API-key tokens accepted (issuer {})", NexlifyClaims.API_KEY_ISSUER);
        return new IssuerRoutingJwtDecoder(decoder, Map.of(NexlifyClaims.API_KEY_ISSUER, apiKeyDecoder(properties)));
    }

    static JwtDecoder apiKeyDecoder(JwtSecurityProperties properties) {
        try {
            ECPublicKey key = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(properties.apiKeyPublicKey())));
            // Spring's withPublicKey() is RSA-only; the processor is the one NimbusJwtDecoder builds itself
            DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
            processor.setJWSKeySelector(new SingleKeyJWSKeySelector<>(JWSAlgorithm.ES256, key));
            processor.setJWTClaimsSetVerifier((claims, context) -> { });
            NimbusJwtDecoder apiKey = new NimbusJwtDecoder(processor);
            apiKey.setJwtValidator(JwtValidators.createDefaultWithIssuer(NexlifyClaims.API_KEY_ISSUER));
            return apiKey;
        } catch (GeneralSecurityException | IllegalArgumentException | ClassCastException e) {
            throw new IllegalStateException("nexlify.security.jwt.api-key-public-key is not a base64 X.509 EC key", e);
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtCurrentUserConverter nexlifyJwtCurrentUserConverter() {
        return new JwtCurrentUserConverter();
    }
}
