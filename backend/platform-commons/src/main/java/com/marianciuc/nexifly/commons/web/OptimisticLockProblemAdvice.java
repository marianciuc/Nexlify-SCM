package com.marianciuc.nexifly.commons.web;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A lost {@code @Version} race ({@link OptimisticLockingFailureException}, incl. JPA's
 * {@code ObjectOptimisticLockingFailureException}) → 409 {@code CONCURRENT_UPDATE} instead of 500: the request was
 * valid, another one changed the resource first; the client reloads and retries (note 05 §7.1). A service with its
 * own code for this case registers an advice of higher precedence (orders: {@code ORDER_CONCURRENT_UPDATE}).
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class OptimisticLockProblemAdvice {

    public static final String DETAIL = "The resource was changed by another request; reload it and retry";

    private static final Logger log = LoggerFactory.getLogger(OptimisticLockProblemAdvice.class);

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handle(OptimisticLockingFailureException ex) {
        log.info("Optimistic lock conflict: {}", ex.getMessage());
        ProblemDetail pd = ProblemDetails.of(HttpStatus.CONFLICT, ErrorCodes.CONCURRENT_UPDATE, DETAIL, null);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
    }
}
