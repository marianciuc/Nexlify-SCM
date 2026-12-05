package com.marianciuc.nexifly.commons.web;

import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Highest-precedence advice: {@link DomainException}, Bean Validation and all standard Spring MVC errors become
 * a Nexlify ProblemDetail. Runs before service-local {@code @RestControllerAdvice} classes, which still handle
 * their own exception types.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ProblemDetailAdvice extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailAdvice.class);

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<ProblemDetail> handleDomain(DomainException ex) {
        if (ex.getHttpStatus().is5xxServerError()) {
            log.error("Domain error {}", ex.getCode(), ex);
        } else {
            log.debug("Domain error {}: {}", ex.getCode(), ex.getMessage());
        }
        ProblemDetail pd = ProblemDetails.of(ex.getHttpStatus(), ex.getCode(), ex.getDetail(), ex.getErrors(), ex.getProperties());
        return ResponseEntity.status(ex.getHttpStatus()).body(pd);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.add(new FieldViolation(fe.getField(), fe.getCode(), fe.getDefaultMessage()));
        }
        for (ObjectError oe : ex.getBindingResult().getGlobalErrors()) {
            errors.add(new FieldViolation(null, oe.getCode(), oe.getDefaultMessage()));
        }
        ProblemDetail pd = ProblemDetails.of(status, ErrorCodes.VALIDATION_FAILED, "Request validation failed", errors);
        return ResponseEntity.status(status).headers(headers).body(pd);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldViolation> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String name = result.getMethodParameter().getParameterName();
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                String field = error instanceof FieldError fe ? fe.getField() : name;
                String[] codes = error.getCodes();
                String code = codes != null && codes.length > 0 ? codes[codes.length - 1] : null;
                errors.add(new FieldViolation(field, code, error.getDefaultMessage()));
            }
        });
        ProblemDetail pd = ProblemDetails.of(status, ErrorCodes.VALIDATION_FAILED, "Request validation failed", errors);
        return ResponseEntity.status(status).headers(headers).body(pd);
    }

    /** Every other Spring MVC error (404 no handler, 405, 415, unreadable body, …) gets {@code code}/{@code correlationId}. */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail pd) {
            ProblemDetails.enrich(pd);
        }
        return response;
    }
}
