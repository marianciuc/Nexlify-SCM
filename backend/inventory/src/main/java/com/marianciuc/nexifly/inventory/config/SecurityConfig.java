package com.marianciuc.nexifly.inventory.config;

import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;

/**
 * ADR-005: platform-commons makes this chain an OAuth2 resource server (Keycloak JWT, identity from claims only)
 * and enables {@code @PreAuthorize}; {@link ActingCompanyFilter} runs after authentication. Every controller method carries its own role expression; {@code /api/**} additionally
 * requires an identity.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterAfter(new ActingCompanyFilter(), AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .build();
    }

    /** Document/order/transfer numbers with slashes (PZ/SZC1/2026/11/0042) are sent URL-encoded as one segment. */
    @Bean
    public HttpFirewall httpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedSlash(true);
        // With Tomcat passthrough the servlet path still contains "%2F", which the percent rule would reject (400 on
        // e.g. GET /documents/WZ%2F2026%2F11%2F0014/pdf through the gateway; MockMvc skips Tomcat and never saw it).
        firewall.setAllowUrlEncodedPercent(true);
        return firewall;
    }

    /** Keep {@code %2F} inside the segment so {@code /{id}} matches; the path variable is decoded by Spring. */
    @Bean
    public TomcatConnectorCustomizer encodedSlashPassthrough() {
        return connector -> connector.setEncodedSolidusHandling("passthrough");
    }
}
