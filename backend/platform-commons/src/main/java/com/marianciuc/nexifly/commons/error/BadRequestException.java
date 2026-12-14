package com.marianciuc.nexifly.commons.error;

import org.springframework.http.HttpStatus;

/**
 * 400 {@code VALIDATION_FAILED}: syntactically invalid input that Bean Validation cannot express (a malformed date,
 * decimal or enum value in a request parameter or body field). Note 05 §7.1: {@code VALIDATION_FAILED} is always 400;
 * a business rule that rejects well-formed input is a {@link ValidationException} (422) with a domain code.
 */
public class BadRequestException extends DomainException {

    public BadRequestException(String detail) {
        super(ErrorCodes.VALIDATION_FAILED, HttpStatus.BAD_REQUEST, detail);
    }
}
