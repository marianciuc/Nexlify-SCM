package com.marianciuc.nexifly.commons.error;

import java.util.List;

import org.springframework.http.HttpStatus;

/**
 * 422: a business rule rejected otherwise well-formed input (note 05 §7.1). Bean Validation failures are 400
 * {@code VALIDATION_FAILED} and are produced by the advice, not by this class.
 */
public class ValidationException extends DomainException {

    public ValidationException(String code, String detail) {
        super(code, HttpStatus.UNPROCESSABLE_CONTENT, detail);
    }

    public ValidationException(String code, String detail, List<FieldViolation> errors) {
        super(code, HttpStatus.UNPROCESSABLE_CONTENT, detail, errors);
    }
}
