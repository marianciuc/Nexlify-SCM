package com.marianciuc.nexifly.commons.web;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Last resort: unexpected exceptions → 500 {@code INTERNAL_ERROR} without leaking the message. */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class FallbackProblemAdvice {

    private static final Logger log = LoggerFactory.getLogger(FallbackProblemAdvice.class);

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handle(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail pd = ProblemDetails.of(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.INTERNAL_ERROR,
                "Unexpected error", null);
        return ResponseEntity.internalServerError().body(pd);
    }
}
