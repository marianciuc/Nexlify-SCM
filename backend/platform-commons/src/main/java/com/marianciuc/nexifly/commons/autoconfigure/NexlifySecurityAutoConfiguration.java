package com.marianciuc.nexifly.commons.autoconfigure;

import com.marianciuc.nexifly.commons.security.CurrentUserMdcFilter;
import com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter;
import com.marianciuc.nexifly.commons.security.ProblemAuthenticationEntryPoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Makes every {@code SecurityFilterChain} of the service an OAuth2 resource server (ADR-005): Spring Security 7
 * applies {@code Customizer<HttpSecurity>} beans to the prototype {@code HttpSecurity}, so a service keeps writing
 * its own chain ({@code authorizeHttpRequests}, public paths) and gets {@code Authorization: Bearer <JWT>}
 * authentication for free. The principal is a {@code CurrentUser} built from the claims only; client-sent
 * {@code X-User-*} headers mean nothing. Forged, expired or wrong-issuer tokens → 401 ProblemDetail. Also enables
 * {@code @PreAuthorize}.
 */
@AutoConfiguration(after = {NexlifyTimeAutoConfiguration.class, NexlifyJwtAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({HttpSecurity.class, BearerTokenAuthenticationFilter.class})
@ConditionalOnBooleanProperty(name = "nexlify.security.enabled", matchIfMissing = true)
@ConditionalOnBean(JwtDecoder.class)
@EnableMethodSecurity
public class NexlifySecurityAutoConfiguration {

    @Bean
    public CurrentUserMdcFilter nexlifyCurrentUserMdcFilter() {
        return new CurrentUserMdcFilter();
    }

    /** Keeps the MDC filter out of the servlet container's chain: it only runs inside the SecurityFilterChain. */
    @Bean
    public FilterRegistrationBean<CurrentUserMdcFilter> nexlifyCurrentUserMdcFilterRegistration(
            CurrentUserMdcFilter filter) {
        FilterRegistrationBean<CurrentUserMdcFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public Customizer<HttpSecurity> nexlifyResourceServerCustomizer(JwtDecoder decoder,
                                                                    JwtCurrentUserConverter converter,
                                                                    CurrentUserMdcFilter mdcFilter) {
        ProblemAuthenticationEntryPoint entryPoint = new ProblemAuthenticationEntryPoint();
        return http -> {
            try {
                http.oauth2ResourceServer(rs -> rs
                                .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(converter))
                                .authenticationEntryPoint(entryPoint))
                        .addFilterAfter(mdcFilter, BearerTokenAuthenticationFilter.class);
            } catch (Exception e) {
                throw new IllegalStateException("Cannot configure the Nexlify resource server", e);
            }
        };
    }

    /**
     * Actuator chain, evaluated before the service's own chain: probes ({@code health}) and the monitoring endpoints
     * ({@code info}, {@code metrics}, {@code prometheus}) answer without a token, as ADR-005 p7 states for the
     * cluster-internal side. They are never public: the gateway denies {@code /actuator/**} except health and the
     * NetworkPolicy {@code allow-prometheus-scrape} admits only the Prometheus pod besides the regular callers.
     * Every other actuator path stays with the service chain. Switch: {@code nexlify.security.actuator-chain.enabled}.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 50)
    @ConditionalOnBooleanProperty(name = "nexlify.security.actuator-chain.enabled", matchIfMissing = true)
    public SecurityFilterChain nexlifyActuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus",
                        "/actuator/metrics", "/actuator/metrics/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable())
                .requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }
}
