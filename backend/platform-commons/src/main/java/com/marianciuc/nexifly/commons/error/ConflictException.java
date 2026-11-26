package com.marianciuc.nexifly.commons.error;

import org.springframework.http.HttpStatus;

/** 409: FSM transition, version or idempotency conflict, e.g. {@code ORDER_INVALID_TRANSITION}. */
public class ConflictException extends DomainException {

    public ConflictException(String code, String detail) {
        super(code, HttpStatus.CONFLICT, detail);
    }
}
