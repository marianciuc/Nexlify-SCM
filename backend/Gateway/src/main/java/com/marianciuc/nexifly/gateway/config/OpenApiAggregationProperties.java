package com.marianciuc.nexifly.gateway.config;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for OpenAPI aggregation feature. These properties allow customization of
 * the service discovery and aggregation behavior.
 */
@Data
@Component
@ConfigurationProperties(prefix = "gateway.openapi.aggregation")
public class OpenApiAggregationProperties {

  /** Whether OpenAPI aggregation is enabled. Default: true */
  private boolean enabled = true;

  /**
   * Services to exclude from OpenAPI aggregation. These services will not appear in the aggregated
   * documentation.
   */
  private Set<String> excludedServices = Set.of("keycloak", "gateway");

  /**
   * Static service URLs mapping (service-name -> baseUrl) used as fallback or for direct access
   * when the DiscoveryClient (Spring Cloud simple discovery) knows no instances. Example: "user-service" -> "http://localhost:8081"
   */
  private Map<String, String> staticServiceUrls = new LinkedHashMap<>();

  /** Connect timeout for fetching a service's /v3/api-docs. Default: 2s */
  private Duration connectTimeout = Duration.ofSeconds(2);

  /**
   * Read timeout for fetching a service's /v3/api-docs. A service that accepts the connection but
   * never answers is skipped after this instead of blocking the aggregated endpoint forever. Default: 5s
   */
  private Duration readTimeout = Duration.ofSeconds(5);

  /** Whether to log detailed information about service discovery and aggregation. Default: false */
  private boolean verboseLogging = false;
}
