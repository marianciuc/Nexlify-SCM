package com.marianciuc.nexifly.logistic.trip;

import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;

/**
 * 422 {@code CONSTRAINT_VIOLATION} of the manual reorder (DLG-404). Not a commons {@code DomainException}: the
 * service-local advice adds the {@code ConstraintViolation} body (as JSON {@code detail} and as {@code violation}).
 */
public class ConstraintViolationException extends RuntimeException {

    private final transient PlanningDtos.ConstraintViolation violation;

    public ConstraintViolationException(PlanningDtos.ConstraintViolation violation) {
        super("Stop " + violation.position() + " late by " + violation.lateMin() + " min");
        this.violation = violation;
    }

    public PlanningDtos.ConstraintViolation getViolation() {
        return violation;
    }
}
