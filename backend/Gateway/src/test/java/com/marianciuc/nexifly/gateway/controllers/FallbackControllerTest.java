package com.marianciuc.nexifly.gateway.controllers;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** T-GW-05 (CB part): the circuit-breaker fallback is a 503 ProblemDetail with code and correlationId. */
class FallbackControllerTest {

  private WebTestClient webTestClient;

  @BeforeEach
  void setUp() {
    webTestClient = WebTestClient.bindToController(new FallbackController()).build();
  }

  @Test
  @DisplayName("fallback of any service is 503 application/problem+json DEPENDENCY_UNAVAILABLE")
  void anyServiceFallbackIsProblemDetail() {
    webTestClient.get().uri("/fallback/user-service")
        .exchange()
        .expectStatus().isEqualTo(503)
        .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.status").isEqualTo(503)
        .jsonPath("$.title").isEqualTo("Service Unavailable")
        .jsonPath("$.code").isEqualTo("DEPENDENCY_UNAVAILABLE")
        .jsonPath("$.instance").isEqualTo("/fallback/user-service")
        .jsonPath("$.detail").isEqualTo(FallbackController.DETAIL)
        .jsonPath("$.correlationId").value(id -> UUID.fromString((String) id))
        .jsonPath("$.error").doesNotExist();
  }

  @Test
  @DisplayName("the request's X-Correlation-Id is echoed in body and header")
  void correlationIdIsPropagated() {
    String correlationId = UUID.randomUUID().toString();
    webTestClient.post().uri("/fallback")
        .header("X-Correlation-Id", correlationId)
        .exchange()
        .expectStatus().isEqualTo(503)
        .expectHeader().valueEquals("X-Correlation-Id", correlationId)
        .expectBody()
        .jsonPath("$.code").isEqualTo("DEPENDENCY_UNAVAILABLE")
        .jsonPath("$.correlationId").isEqualTo(correlationId);
  }
}
