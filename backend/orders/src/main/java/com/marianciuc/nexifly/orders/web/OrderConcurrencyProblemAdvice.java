package com.marianciuc.nexifly.orders.web;

import com.marianciuc.nexifly.commons.web.OptimisticLockProblemAdvice;
import com.marianciuc.nexifly.commons.web.ProblemDetails;
import com.marianciuc.nexifly.orders.domain.OrderErrors;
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
 * Note 08 I5: concurrent changes of an order are guarded by {@code @Version} and answer 409
 * {@code ORDER_CONCURRENT_UPDATE} (the orders-specific variant of the commons {@code CONCURRENT_UPDATE}; takes
 * precedence over {@link OptimisticLockProblemAdvice}).
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OrderConcurrencyProblemAdvice {

    private static final Logger log = LoggerFactory.getLogger(OrderConcurrencyProblemAdvice.class);

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> concurrentUpdate(OptimisticLockingFailureException ex) {
        log.info("Concurrent order update: {}", ex.getMessage());
        ProblemDetail pd = ProblemDetails.of(HttpStatus.CONFLICT, OrderErrors.ORDER_CONCURRENT_UPDATE,
                "The order was changed by another request; reload it and retry", null);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(pd);
    }
}
