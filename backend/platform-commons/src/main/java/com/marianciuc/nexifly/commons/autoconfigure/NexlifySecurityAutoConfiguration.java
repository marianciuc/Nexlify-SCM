package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;

import com.marianciuc.nexifly.commons.security.GatewayHeadersAuthenticationFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

/**
 * Plugs {@link GatewayHeadersAuthenticationFilter} into every {@code SecurityFilterChain} the service builds
 * (Spring Security 7 applies {@code Customizer<HttpSecurity>} beans to the prototype {@code HttpSecurity}) and
 * enables {@code @PreAuthorize}.
 *
 * <p>Fail-closed: the HMAC secret comes from {@code nexlify.security.internal-secret} (or env
 * {@code NEXLIFY_INTERNAL_SECRET}). When it is blank the context fails to start, unless
 * {@code nexlify.security.allow-insecure-dev=true}, in which case identity headers are trusted unsigned and a WARN
 * is logged. {@link InsecureDevEnvironmentPostProcessor} turns the opt-out on (lowest precedence) only for the
 * {@code local}/{@code test} profiles and Spring Boot test contexts.
 */
@AutoConfiguration(after = NexlifyTimeAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(HttpSecurity.class)
@ConditionalOnBooleanProperty(name = "nexlify.security.enabled", matchIfMissing = true)
@EnableMethodSecurity
public class NexlifySecurityAutoConfiguration {

    public static final String SECRET_PROPERTY = "nexlify.security.internal-secret";
    public static final String ALLOW_INSECURE_PROPERTY = "nexlify.security.allow-insecure-dev";

    private static final Logger log = LoggerFactory.getLogger(NexlifySecurityAutoConfiguration.class);

    @Bean
    public GatewayHeadersAuthenticationFilter nexlifyGatewayHeadersAuthenticationFilter(
            @Value("${" + SECRET_PROPERTY + ":${NEXLIFY_INTERNAL_SECRET:}}") String internalSecret,
            @Value("${" + ALLOW_INSECURE_PROPERTY + ":false}") boolean allowInsecureDev,
            ObjectProvider<Clock> clock) {
        if (internalSecret != null && !internalSecret.isBlank()) {
            return new GatewayHeadersAuthenticationFilter(internalSecret, clock.getIfAvailable(Clock::systemUTC));
        }
        if (!allowInsecureDev) {
            throw new IllegalStateException("Nexlify gateway identity: no internal secret configured. Set "
                    + SECRET_PROPERTY + " (or env NEXLIFY_INTERNAL_SECRET) to the gateway's HMAC secret. For local "
                    + "development only, set " + ALLOW_INSECURE_PROPERTY + "=true to trust X-User-* headers unsigned.");
        }
        log.warn("!!! INSECURE: {} is blank and {}=true - X-User-*/X-Tenant-* headers are trusted WITHOUT a "
                + "signature. Never run like this outside local development/tests. !!!",
                SECRET_PROPERTY, ALLOW_INSECURE_PROPERTY);
        return GatewayHeadersAuthenticationFilter.insecure();
    }

    /**
     * Keeps the filter out of the servlet container's own filter chain: it must only run inside the
     * {@code SecurityFilterChain}.
     */
    @Bean
    public FilterRegistrationBean<GatewayHeadersAuthenticationFilter> nexlifyGatewayHeadersFilterRegistration(
            GatewayHeadersAuthenticationFilter filter) {
        FilterRegistrationBean<GatewayHeadersAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public Customizer<HttpSecurity> nexlifyGatewayHeadersCustomizer(GatewayHeadersAuthenticationFilter filter) {
        return http -> http.addFilterBefore(filter, AnonymousAuthenticationFilter.class);
    }
}
