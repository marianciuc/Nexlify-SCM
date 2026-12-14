package com.marianciuc.nexifly.commons.error;

import org.springframework.http.HttpStatus;

/** 404. Also used for resources of another tenant (IDOR → 404, never 403). */
public class NotFoundException extends DomainException {

    public NotFoundException(String detail) {
        this(ErrorCodes.NOT_FOUND, detail);
    }

    public NotFoundException(String code, String detail) {
        super(code, HttpStatus.NOT_FOUND, detail);
    }
}
