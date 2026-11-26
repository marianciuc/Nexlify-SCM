package com.marianciuc.nexifly.commons.error;

import org.springframework.http.HttpStatus;

/** 403: missing role or capability ({@code FORBIDDEN_ROLE}, {@code FORBIDDEN_CAPABILITY}). Not for foreign tenants. */
public class ForbiddenException extends DomainException {

    public ForbiddenException(String code, String detail) {
        super(code, HttpStatus.FORBIDDEN, detail);
    }
}
