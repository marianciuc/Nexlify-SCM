package com.marianciuc.nexifly.gateway.routing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marianciuc.nexifly.gateway.GatewayApplication;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for Gateway routing and edge security.
 *
 * <p>F-45: every downstream service is a local stub (never the real dev stack on :8081-8089), so the
 * aggregated OpenAPI endpoint does not depend on what is running on the machine or how loaded it is.
 * One stub accepts the connection and never answers; the gateway must skip it after its read timeout
 * and still return the specs of all the others.
 */
@SpringBootTest(
    classes = GatewayApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "15000")
@ActiveProfiles("test")
public class RoutingIntegrationTest {

  /** service-url property -> stub name; {@link #HANGING} accepts connections but never answers. */
  private static final Map<String, String> DOWNSTREAM = new LinkedHashMap<>();
  private static final Map<String, DisposableServer> STUBS = new LinkedHashMap<>();
  private static final String HANGING = "integration";
  private static final String CORRELATION = "X-Correlation-Id";

  static {
    DOWNSTREAM.put("USER_SERVICE_URL", "users");
    DOWNSTREAM.put("ORDER_SERVICE_URL", "orders");
    DOWNSTREAM.put("INVENTORY_SERVICE_URL", "inventory");
    DOWNSTREAM.put("LOGISTICS_SERVICE_URL", "logistics");
    DOWNSTREAM.put("BILLING_SERVICE_URL", "billing");
    DOWNSTREAM.put("NOTIFICATION_SERVICE_URL", "notification");
    DOWNSTREAM.put("ANALYTICS_SERVICE_URL", "analytics");
    DOWNSTREAM.put("RFQ_SERVICE_URL", "rfq");
    DOWNSTREAM.put("INTEGRATION_SERVICE_URL", HANGING);
    DOWNSTREAM.values().forEach(name -> STUBS.put(name, stub(name)));
  }

  private static DisposableServer stub(String name) {
    String spec =
        ("{\"openapi\":\"3.0.1\",\"info\":{\"title\":\"%s\",\"version\":\"1\"},"
                + "\"tags\":[{\"name\":\"%s-stub\"}],"
                + "\"paths\":{\"/api/v1/%s/stub-ping\":{\"get\":{\"responses\":{\"200\":{\"description\":\"ok\"}}}}},"
                + "\"components\":{\"schemas\":{\"%sStub\":{\"type\":\"object\"}}}}")
            .formatted(name, name, name, name);
    return HttpServer.create()
        .host("127.0.0.1")
        .port(0)
        .route(
            routes ->
                routes
                    .get(
                        "/v3/api-docs",
                        (req, res) ->
                            HANGING.equals(name)
                                ? Mono.never()
                                : res.header("Content-Type", "application/json")
                                    .sendString(Mono.just(spec)))
                    // Like CorrelationIdFilter of the services: echoes the id it received.
                    .post(
                        "/api/v1/auth/login",
                        (req, res) ->
                            res.header(CORRELATION, String.valueOf(req.requestHeaders().get(CORRELATION)))
                                .header("Content-Type", "application/json")
                                .sendString(Mono.just("{}"))))
        .bindNow();
  }

  @DynamicPropertySource
  static void downstream(DynamicPropertyRegistry registry) {
    DOWNSTREAM.forEach(
        (key, name) -> registry.add(key, () -> "http://127.0.0.1:" + STUBS.get(name).port()));
    // Short read timeout keeps the hanging stub cheap; healthy local stubs answer in milliseconds.
    registry.add("gateway.openapi.aggregation.read-timeout", () -> "2s");
  }

  @AfterAll
  static void stopStubs() {
    STUBS.values().forEach(DisposableServer::disposeNow);
  }

  @Autowired private WebTestClient webTestClient;

  @Test
  @DisplayName("Should route to Swagger UI")
  void shouldRouteToSwaggerUI() {
    webTestClient
        .get()
        .uri("/swagger-ui.html")
        .exchange()
        .expectStatus().is3xxRedirection();
  }

  @Test
  @DisplayName("Should route to API docs")
  void shouldRouteToApiDocs() {
    webTestClient
        .get()
        .uri("/v3/api-docs")
        .exchange()
        .expectStatus().isOk();
  }

  @Test
  @DisplayName("Should route to aggregated API docs")
  void shouldRouteToAggregatedApiDocs() throws Exception {
    String body =
        webTestClient
            .get()
            .uri("/v3/api-docs/aggregated")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .returnResult()
            .getResponseBody();

    JsonNode spec = new ObjectMapper().readTree(body);
    assertThat(spec.path("openapi").asText()).isEqualTo("3.0.3");
    JsonNode paths = spec.path("paths");
    DOWNSTREAM.values().stream()
        .filter(name -> !HANGING.equals(name))
        .forEach(
            name -> {
              assertThat(paths.has("/api/v1/" + name + "/stub-ping")).as(name + " path").isTrue();
              assertThat(spec.path("components").path("schemas").has(name + "Stub"))
                  .as(name + " schema")
                  .isTrue();
            });
    // The non-answering service is skipped after the read timeout instead of hanging the endpoint.
    assertThat(paths.has("/api/v1/" + HANGING + "/stub-ping")).isFalse();
    assertThat(paths.size()).isEqualTo(DOWNSTREAM.size() - 1);
  }

  @Test
  @DisplayName("Routed answer carries the client's X-Correlation-Id once (gateway + service must not duplicate it)")
  void routedAnswerCarriesOneCorrelationId() {
    String id = java.util.UUID.randomUUID().toString();
    webTestClient
        .post()
        .uri("/api/v1/auth/login")
        .header(CORRELATION, id)
        .header("Content-Type", "application/json")
        .bodyValue("{}")
        .exchange()
        .expectStatus().isOk()
        .expectHeader().values(CORRELATION, values -> assertThat(values).containsExactly(id));
  }

  @Test
  @DisplayName("Non-UUID X-Correlation-Id is replaced by a generated UUID, still a single value")
  void invalidCorrelationIdIsReplaced() {
    webTestClient
        .post()
        .uri("/api/v1/auth/login")
        .header(CORRELATION, "not-a-uuid")
        .header("Content-Type", "application/json")
        .bodyValue("{}")
        .exchange()
        .expectHeader()
        .values(
            CORRELATION,
            values -> {
              assertThat(values).hasSize(1);
              assertThat(java.util.UUID.fromString(values.get(0))).isNotNull();
            });
  }

  @Test
  @DisplayName("Should route to fallback controller for user service")
  void shouldRouteToFallbackControllerForUserService() {
    webTestClient
        .get()
        .uri("/fallback/user-service")
        .exchange()
        .expectStatus().is5xxServerError()
        .expectBody(String.class)
        .consumeWith(
            response -> {
              assertTrue(
                  response.getResponseBody() != null
                      && response.getResponseBody().contains("User service is currently unavailable"));
            });
  }

  @Test
  @DisplayName("Should route to fallback controller for unknown service")
  void shouldRouteToFallbackControllerForUnknownService() {
    webTestClient
        .get()
        .uri("/fallback/unknown-service")
        .exchange()
        .expectStatus().is5xxServerError();
  }

  @Test
  @DisplayName("Should route to actuator health endpoint")
  void shouldRouteToActuatorHealthEndpoint() {
    webTestClient
        .get()
        .uri("/actuator/health")
        .exchange()
        .expectStatus().isOk();
  }

  @Test
  @DisplayName("Should return 401 Unauthorized for protected endpoints without authentication")
  void shouldReturn401UnauthorizedForProtectedEndpointsWithoutAuthentication() {
    webTestClient
        .get()
        .uri("/api/v1/users/profile")
        .exchange()
        .expectStatus().isUnauthorized();
  }
}
