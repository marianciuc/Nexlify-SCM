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
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;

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
}
