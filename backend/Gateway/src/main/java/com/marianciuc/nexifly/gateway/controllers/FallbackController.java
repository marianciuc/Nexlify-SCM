package com.marianciuc.nexifly.gateway.controllers;

import java.net.URI;
import java.util.UUID;

import com.marianciuc.nexifly.gateway.web.GatewayProblems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Circuit-breaker fallback (vault 31 §4): an open breaker forwards here and the client gets 503
 * {@code application/problem+json} with {@code code = DEPENDENCY_UNAVAILABLE} (note 05 §7.1: "зависимость
 * недоступна (CircuitBreaker открыт)") and the request's {@code correlationId}. Every HTTP method: the breaker
 * forwards the original request (POST stays POST).
 */
@RestController
@RequestMapping("/fallback")
@Slf4j
@Tag(name = "Fallback", description = "Circuit breaker fallback endpoints")
public class FallbackController {

  public static final String CODE = "DEPENDENCY_UNAVAILABLE";
  static final String DETAIL = "The requested service is currently unavailable. Please try again later.";

  @RequestMapping({"", "/**"})
  @Operation(summary = "Default fallback endpoint", description = "Provides graceful degradation response when circuit breakers are triggered for any service")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "503", description = "Service temporarily unavailable due to circuit breaker activation", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
      })
  public ResponseEntity<ProblemDetail> fallback(ServerHttpRequest request) {
    String correlationId = request.getHeaders().getFirst(GatewayProblems.CORRELATION_ID_HEADER);
    if (correlationId == null || correlationId.isBlank()) {
      correlationId = UUID.randomUUID().toString();
    }
    String path = request.getPath().value();
    log.error("[{}] Circuit breaker fallback for {}", correlationId, path);
    ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, DETAIL);
    pd.setInstance(URI.create(path));
    pd.setProperty("code", CODE);
    pd.setProperty("correlationId", correlationId);
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(GatewayProblems.CORRELATION_ID_HEADER, correlationId)
        .body(pd);
  }
}
