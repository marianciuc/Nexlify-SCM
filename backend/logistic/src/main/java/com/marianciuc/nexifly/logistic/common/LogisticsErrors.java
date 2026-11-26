package com.marianciuc.nexifly.logistic.common;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;

/** Factory for the error codes the frontend branches on (frontend-api-map §1.3, §11). */
public final class LogisticsErrors {

    private LogisticsErrors() {
    }

    public static DomainException notFound(String what) {
        return new NotFoundException("NOT_FOUND", what + " not found");
    }

    public static DomainException conflict(String code, String detail) {
        return new ConflictException(code, detail);
    }

    public static DomainException unprocessable(String code, String detail) {
        return new ValidationException(code, detail);
    }
}
