package com.marianciuc.nexifly.logistic.web;

import java.util.List;

import com.marianciuc.nexifly.commons.web.ProblemDetails;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.trip.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 422 {@code CONSTRAINT_VIOLATION} (DLG-404): the violated constraint is the JSON {@code detail} (the UI's ApiError
 * only keeps {@code code}/{@code detail}) and also the {@code violation} property.
 */
@RestControllerAdvice
public class LogisticsProblemAdvice {

    private final Json json;

    public LogisticsProblemAdvice(Json json) {
        this.json = json;
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> constraint(ConstraintViolationException ex) {
        ProblemDetail pd = ProblemDetails.of(HttpStatus.UNPROCESSABLE_CONTENT, "CONSTRAINT_VIOLATION",
                json.write(ex.getViolation()), List.of());
        pd.setProperty("violation", ex.getViolation());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(pd);
    }
}
