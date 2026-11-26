package com.marianciuc.nexifly.commons.context;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Reads {@code X-Correlation-Id} (UUID; anything else is replaced), generates one when absent, binds it to the
 * MDC for the request and echoes it in the response header. Runs before Spring Security.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        UUID id = CorrelationId.parse(request.getHeader(CorrelationId.HEADER)).orElseGet(UUID::randomUUID);
        MDC.put(CorrelationId.MDC_KEY, id.toString());
        response.setHeader(CorrelationId.HEADER, id.toString());
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(CorrelationId.MDC_KEY);
        }
    }
}
