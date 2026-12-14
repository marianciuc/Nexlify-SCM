package com.marianciuc.nexifly.commons.web;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a Nexlify ProblemDetail straight to the servlet response, for filters that answer before the
 * DispatcherServlet (so no {@code @RestControllerAdvice} is involved).
 */
public final class ProblemResponses {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ProblemResponses() {
    }

    public static void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code,
                             String detail) throws IOException {
        ProblemDetail pd = ProblemDetails.of(status, code, detail, null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", pd.getType() == null ? "about:blank" : pd.getType().toString());
        body.put("title", pd.getTitle());
        body.put("status", pd.getStatus());
        body.put("detail", pd.getDetail());
        body.put("instance", request.getRequestURI());
        if (pd.getProperties() != null) {
            body.putAll(pd.getProperties());
        }
        response.resetBuffer();
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getOutputStream().write(MAPPER.writeValueAsBytes(body));
        response.flushBuffer();
    }
}
