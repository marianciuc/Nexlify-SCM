package com.marianciuc.nexifly.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.config.OpenApiAggregationProperties;
import com.marianciuc.nexifly.gateway.domain.SessionData;
import io.swagger.v3.oas.models.OpenAPI;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

/** T-GW (BL-42 coverage gap): OpenAPI aggregation without a Spring context, every fetch outcome and merge branch. */
class OpenApiAggregationServiceTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private ServiceDiscoveryService discovery;
  private RestTemplate rest;
  private OpenApiAggregationProperties properties;
  private OpenApiAggregationService service;

  @BeforeEach
  void setUp() {
    discovery = mock(ServiceDiscoveryService.class);
    rest = mock(RestTemplate.class);
    properties = new OpenApiAggregationProperties();
    service = new OpenApiAggregationService(discovery, properties, rest, mapper);
  }

  private ServiceInstance instance(String uri) {
    ServiceInstance i = mock(ServiceInstance.class);
    when(i.getUri()).thenReturn(URI.create(uri));
    return i;
  }

  @Test
  void fetchUsesTheDiscoveredInstanceFirst() {
    ServiceInstance orders = instance("http://orders:8082");
    when(discovery.getServiceInstance("orders")).thenReturn(orders);
    when(rest.getForObject("http://orders:8082/v3/api-docs", String.class)).thenReturn("{\"openapi\":\"3.0.1\"}");

    assertThat(service.fetchOpenApiSpec("orders").get("openapi").asText()).isEqualTo("3.0.1");
  }

  @Test
  void fetchFallsBackToTheStaticUrlAndReturnsNullWithoutAnyUrl() {
    properties.setStaticServiceUrls(Map.of("users", "http://users:8081"));
    when(rest.getForObject("http://users:8081/v3/api-docs", String.class)).thenReturn("{\"paths\":{}}");

    assertThat(service.fetchOpenApiSpec("users")).isNotNull();
    assertThat(service.fetchOpenApiSpec("unknown")).isNull();

    properties.setStaticServiceUrls(null);
    assertThat(service.fetchOpenApiSpec("users")).isNull();
  }

  @Test
  void fetchSwallowsEmptyBodiesAndEveryKindOfError() {
    properties.setStaticServiceUrls(Map.of("a", "http://a", "b", "http://b", "c", "http://c", "d", "http://d"));
    when(rest.getForObject("http://a/v3/api-docs", String.class)).thenReturn(null);
    when(rest.getForObject("http://b/v3/api-docs", String.class))
        .thenThrow(new HttpClientErrorException(HttpStatus.NOT_FOUND));
    when(rest.getForObject("http://c/v3/api-docs", String.class)).thenThrow(new ResourceAccessException("refused"));
    when(rest.getForObject("http://d/v3/api-docs", String.class)).thenReturn("{not json");

    assertThat(service.fetchOpenApiSpec("a")).isNull();
    assertThat(service.fetchOpenApiSpec("b")).isNull();
    assertThat(service.fetchOpenApiSpec("c")).isNull();
    assertThat(service.fetchOpenApiSpec("d")).isNull();
  }

  @Test
  void aggregationMergesPathsComponentsAndTagsOfAllServices() {
    when(discovery.discoverApiServices()).thenReturn(List.of("orders"));
    ServiceInstance orders = instance("http://orders:8082");
    when(discovery.getServiceInstance("orders")).thenReturn(orders);
    Map<String, String> statics = new LinkedHashMap<>();
    statics.put("users", "http://users:8081");
    statics.put("down", "http://down:1");
    properties.setStaticServiceUrls(statics);
    when(rest.getForObject("http://orders:8082/v3/api-docs", String.class)).thenReturn("""
        {"paths": {"/api/v1/orders": {"get": {}}},
         "components": {"schemas": {"Order": {"type": "object"}}, "responses": {"R": {}}, "parameters": {"P": {}},
                        "examples": {"E": {}}, "requestBodies": {"B": {}}, "headers": {"H": {}},
                        "securitySchemes": {"jwt": {"type": "http"}}, "links": {"L": {}}, "callbacks": {"C": {}},
                        "extra": []},
         "tags": [{"name": "orders", "description": "Orders"}, {"description": "nameless"}]}""");
    when(rest.getForObject("http://users:8081/v3/api-docs", String.class)).thenReturn("""
        {"paths": [], "components": [], "tags": [{"name": "orders"}, {"name": "users"}]}""");
    when(rest.getForObject(eq("http://down:1/v3/api-docs"), eq(String.class)))
        .thenThrow(new ResourceAccessException("down"));

    JsonNode spec = service.getAggregatedOpenApiSpec();

    assertThat(spec.get("paths").has("/api/v1/orders")).isTrue();
    JsonNode components = spec.get("components");
    assertThat(components.fieldNames()).toIterable().containsExactlyInAnyOrder("schemas", "responses",
        "parameters", "examples", "requestBodies", "headers", "securitySchemes", "links", "callbacks");
    assertThat(spec.get("tags")).hasSize(2);
    assertThat(spec.findValuesAsText("description"))
        .contains("[orders] Orders", "Operations from users service");
  }

  @Test
  void aggregationWithoutServicesHasNoComponentsOrTags() {
    when(discovery.discoverApiServices()).thenReturn(List.of());
    properties.setStaticServiceUrls(null);

    JsonNode spec = service.getAggregatedOpenApiSpec();

    assertThat(spec.has("components")).isFalse();
    assertThat(spec.has("tags")).isFalse();
    assertThat(spec.get("paths")).isEmpty();
  }

  @Test
  void openApiObjectIsConvertedOrFallsBackToTheDefault() {
    when(discovery.discoverApiServices()).thenReturn(List.of());
    OpenAPI api = service.getAggregatedOpenApiObject();
    assertThat(api.getInfo().getTitle()).isEqualTo("Nexlify SCM - Aggregated API Documentation");

    when(discovery.discoverApiServices()).thenThrow(new IllegalStateException("boom"));
    OpenAPI fallback = service.getAggregatedOpenApiObject();
    assertThat(fallback.getServers()).hasSize(1);
    assertThat(fallback.getComponents()).isNotNull();
  }

  @Test
  void openApiObjectFallsBackWhenNoSpecIsAvailable() {
    OpenApiAggregationService nullSpec = new OpenApiAggregationService(discovery, properties, rest, mapper) {
      @Override
      public JsonNode getAggregatedOpenApiSpec() {
        return null;
      }
    };
    assertThat(nullSpec.getAggregatedOpenApiObject().getInfo().getVersion()).isEqualTo("1.0.0");
  }

  @Test
  void sessionDataDefaultsMissingListsToEmpty() {
    SessionData s = new SessionData(null, "a@b", null, null, null, "jwt");
    assertThat(s.roles()).isEmpty();
    assertThat(s.companyCapabilities()).isEmpty();
    assertThat(new SessionData(null, null, null, List.of("R"), List.of("BUY"), null).roles()).containsExactly("R");
  }
}
