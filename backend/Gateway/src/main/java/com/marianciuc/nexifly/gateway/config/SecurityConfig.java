package com.marianciuc.nexifly.gateway.config;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.firewall.ServerWebExchangeFirewall;
import org.springframework.security.web.server.firewall.StrictServerWebExchangeFirewall;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

/**
 * Edge security (vault 31 §3/§4). Token checks for {@code /api/**} are done by {@code OpaqueTokenGlobalFilter}
 * (it needs the route to be resolved); this chain only exposes what the edge may expose: API routes, the WebSocket
 * proxy, health, fallback and API docs. Everything else (other actuator endpoints, unknown paths) is denied.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

  private final int serverPort;
  private final int managementServerPort;

  public SecurityConfig(@Value("${server.port:8090}") int serverPort,
                        @Value("${management.server.port:${server.port:8090}}") int managementServerPort) {
    this.serverPort = serverPort;
    this.managementServerPort = managementServerPort;
  }

  @Bean
  public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http) {
    return http
        .csrf(ServerHttpSecurity.CsrfSpec::disable)
        .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
        .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
        .logout(ServerHttpSecurity.LogoutSpec::disable)
        .cors(Customizer.withDefaults())
        .authorizeExchange(exchanges -> exchanges
            .pathMatchers(HttpMethod.OPTIONS).permitAll()
            .pathMatchers("/actuator/health", "/actuator/health/**").permitAll()
            // metrics only on a separate management port (k8s 8091, not published by Service/Ingress)
            .matchers(managementOnly("/actuator/prometheus")).permitAll()
            .pathMatchers("/actuator/**").denyAll()
            .pathMatchers("/api/**", "/ws/**", "/fallback/**").permitAll()
            .pathMatchers("/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**", "/webjars/**",
                "/*/v3/api-docs/**").permitAll()
            .anyExchange().denyAll())
        .build();
  }

  /**
   * Matches {@code path} only when the request arrived on the management port and that port differs from the public
   * {@code server.port}; with a shared port (local dev) the metrics endpoint stays denied.
   */
  private ServerWebExchangeMatcher managementOnly(String path) {
    ServerWebExchangeMatcher pathMatcher = ServerWebExchangeMatchers.pathMatchers(path);
    return exchange -> {
      var local = exchange.getRequest().getLocalAddress();
      boolean managementPort = managementServerPort != serverPort && local != null
          && local.getPort() == managementServerPort;
      return managementPort ? pathMatcher.matches(exchange) : ServerWebExchangeMatcher.MatchResult.notMatch();
    };
  }

  /**
   * Dispute / risk-review ids are human numbers with slashes ({@code SPR/2026/11/0007}) sent URL-encoded; they must
   * reach orders as {@code %2F} unchanged (the default strict firewall rejects them with 400).
   */
  @Bean
  public ServerWebExchangeFirewall serverWebExchangeFirewall() {
    StrictServerWebExchangeFirewall firewall = new StrictServerWebExchangeFirewall();
    firewall.setAllowUrlEncodedSlash(true);
    return firewall;
  }

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
