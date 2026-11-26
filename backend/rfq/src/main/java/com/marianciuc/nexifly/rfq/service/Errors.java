package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.http.HttpStatus;

/** Error codes the RFQ screens branch on (frontend map §1.3, note 23 §7). */
final class Errors {
    private Errors() {
    }

    static NotFoundException notFound(String what) {
        return new NotFoundException(what + " not found");
    }

    static DomainException conflict(String code, String detail) {
        return new ConflictException(code, detail);
    }

    static DomainException unprocessable(String code, String detail) {
        return new ValidationException(code, detail);
    }

    static DomainException forbidden(String code, String detail) {
        return new ForbiddenException(code, detail);
    }

    static DomainException status(String code, HttpStatus status, String detail) {
        return new DomainException(code, status, detail);
    }
}
