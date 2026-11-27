package com.marianciuc.nexifly.users.auth;

import com.marianciuc.nexifly.users.auth.TokenIntrospectionService.Introspection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal opaque-token introspection (vault 31 §5): notification resolves the opaque token of a STOMP CONNECT here.
 * Only the system identity ({@code SYSTEM_INTERNAL}, client credentials of {@code nexlify-internal}) may call it; the
 * path is not routed by the gateway (only {@code /api/**} is), so it is reachable from inside the cluster only
 * (NetworkPolicy {@code allow-users}).
 */
@RestController
public class TokenIntrospectionController {

    public record IntrospectRequest(@NotBlank @Size(max = 512) String token) {
    }

    private final TokenIntrospectionService introspection;

    public TokenIntrospectionController(TokenIntrospectionService introspection) {
        this.introspection = introspection;
    }

    /** RFC 7662-style answer (active, sub, companyId, roles, exp, email); inactive tokens get only active = false. */
    @PostMapping("/internal/token/introspect")
    @PreAuthorize("hasRole('SYSTEM_INTERNAL')")
    public Introspection introspect(@Valid @RequestBody IntrospectRequest body) {
        return introspection.introspect(body.token());
    }
}
