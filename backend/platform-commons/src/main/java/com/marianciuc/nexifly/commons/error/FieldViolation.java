package com.marianciuc.nexifly.commons.error;

/** One entry of {@code errors[]} in a ProblemDetail (frontend {@code ApiFieldError}). */
public record FieldViolation(String field, String code, String message) {
}
