package com.marianciuc.nexifly.commons.web;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Method-security denials ({@code @PreAuthorize}) thrown inside controllers: anonymous → 401 {@code AUTH_REQUIRED},
 * authenticated without the role → 403 {@code FORBIDDEN_ROLE}. Without this a service's catch-all handler would
 * turn them into 500.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class SecurityProblemAdvice {

    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || trustResolver.isAnonymous(auth)) {
            return unauthorized();
        }
        ProblemDetail pd = ProblemDetails.of(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN_ROLE, "Access denied", null);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(pd);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthentication(AuthenticationException ex) {
        return unauthorized();
    }

    private static ResponseEntity<ProblemDetail> unauthorized() {
        ProblemDetail pd = ProblemDetails.of(HttpStatus.UNAUTHORIZED, ErrorCodes.AUTH_REQUIRED, "Authentication required", null);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(pd);
    }
}
