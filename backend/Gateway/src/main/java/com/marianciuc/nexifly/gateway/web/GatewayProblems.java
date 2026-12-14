package com.marianciuc.nexifly.gateway.web;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * The Nexlify ProblemDetail shape at the edge (note 05 §7.1, {@code docs/contracts/error-codes.md} §0):
 * {@code application/problem+json} with {@code type, title, status, detail, instance, code, correlationId}. Used by
 * the global filters, which answer before any controller (and so without Spring's ProblemDetail encoder).
 */
public final class GatewayProblems {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";

    private static final ObjectMapper JSON = new ObjectMapper();

    private GatewayProblems() {
    }

    /** Ordered body map; {@code correlationId} is the request's {@code X-Correlation-Id} (set by the logging filter). */
    public static Map<String, Object> body(HttpStatus status, String code, String detail, String instance,
                                           String correlationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("detail", detail);
        body.put("instance", instance);
        body.put("code", code);
        body.put("correlationId", correlationId == null ? "" : correlationId);
        return body;
    }

    public static String correlationId(ServerWebExchange exchange) {
        return Optional.ofNullable(exchange.getRequest().getHeaders().getFirst(CORRELATION_ID_HEADER)).orElse("");
    }

    /** Writes the problem as the complete response (status, content type, JSON body). */
    public static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code, String detail) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        byte[] bytes;
        try {
            bytes = JSON.writeValueAsBytes(body(status, code, detail, exchange.getRequest().getPath().value(),
                    correlationId(exchange)));
        } catch (JsonProcessingException e) {
            bytes = ("{\"status\":" + status.value() + ",\"code\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
