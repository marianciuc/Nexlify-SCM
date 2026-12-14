package com.marianciuc.nexifly.billing.config;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.firewall.StrictHttpFirewall;

/**
 * Stateless OAuth2 resource server (ADR-005, added by platform-commons): identity only from the Keycloak JWT claims. The Stripe webhook is public and
 * authenticated by its signature only (vault 11 §9).
 *
 * <p>Invoice ids on the wire are the human numbers ({@code FV/2026/11/00127}); the frontend sends them
 * URL-encoded in a path segment ({@code FV%2F2026%2F11%2F00127}), so encoded slashes are let through the
 * firewall and Tomcat (passthrough) and decoded per segment by the PathPattern matcher.
 */
@Configuration
public class SecurityConfig {

    public static final String WEBHOOK_PATH = "/api/v1/billing/webhooks/stripe";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(WEBHOOK_PATH).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .build();
    }

    @Bean
    public StrictHttpFirewall billingHttpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedSlash(true);
        // With Tomcat passthrough the decoded servlet path still contains "%2F", which the percent rule would reject.
        firewall.setAllowUrlEncodedPercent(true);
        return firewall;
    }

    @Bean
    public WebSecurityCustomizer billingFirewallCustomizer(StrictHttpFirewall billingHttpFirewall) {
        return web -> web.httpFirewall(billingHttpFirewall);
    }

    @Bean
    public TomcatConnectorCustomizer encodedSlashPassthrough() {
        return (Connector connector) -> connector.setEncodedSolidusHandling("passthrough");
    }
}
