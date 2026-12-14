package com.marianciuc.nexifly.users.config;

import com.marianciuc.nexifly.commons.security.ProblemAuthenticationEntryPoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless chain. users is an OAuth2 resource server like every service (ADR-005): platform-commons adds
 * {@code oauth2ResourceServer(jwt)} to this chain, the identity comes only from the claims of the Keycloak access
 * JWT the gateway forwards; authorization is {@code @PreAuthorize} per endpoint. Login, code exchange, refresh,
 * logout, invitations, NIP lookup and registration stay public.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint(new ProblemAuthenticationEntryPoint()))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh",
                                "/api/v1/auth/exchange-code", "/api/v1/companies/register").permitAll()
                        .requestMatchers("/api/v1/auth/logout", "/api/v1/auth/invitations/**",
                                "/api/v1/companies/validate-tax-id").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/plans").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // vault 31 §5: opaque-token introspection, SYSTEM_INTERNAL only (@PreAuthorize)
                        .requestMatchers(HttpMethod.POST, "/internal/token/introspect").authenticated()
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }
}
