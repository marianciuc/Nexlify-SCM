package com.marianciuc.nexifly.commons.error;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.HttpStatus;

/**
 * Base of every business error. Rendered by {@code ProblemDetailAdvice} as RFC 9457 ProblemDetail with
 * {@code code}, {@code detail}, {@code errors[]} and {@code correlationId}.
 */
public class DomainException extends RuntimeException {

    private final String code;
    private final HttpStatus httpStatus;
    private final transient List<FieldViolation> errors;
    private final transient Map<String, Object> properties = new LinkedHashMap<>();

    public DomainException(String code, HttpStatus httpStatus, String detail) {
        this(code, httpStatus, detail, List.of());
    }

    public DomainException(String code, HttpStatus httpStatus, String detail, List<FieldViolation> errors) {
        super(detail);
        this.code = Objects.requireNonNull(code, "code");
        this.httpStatus = Objects.requireNonNull(httpStatus, "httpStatus");
        this.errors = errors == null ? List.of() : List.copyOf(errors);
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDetail() {
        return getMessage();
    }

    public List<FieldViolation> getErrors() {
        return errors;
    }

    /** Extra top-level ProblemDetail members (e.g. {@code limit}, {@code max}); empty by default. */
    public Map<String, Object> getProperties() {
        return Map.copyOf(properties);
    }

    /** Adds an extra ProblemDetail member and returns {@code this} for chaining. */
    public DomainException withProperty(String key, Object value) {
        properties.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
        return this;
    }
}
