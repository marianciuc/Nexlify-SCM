package com.marianciuc.nexifly.users.auth;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.users.company.EmployeeService;
import com.marianciuc.nexifly.users.company.dto.InvitationInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/auth} (map §2, §1.6). Login, exchange-code, refresh, logout and the invitation endpoints are public;
 * {@code me}, {@code sessions} need the session's Keycloak JWT, which the gateway forwards for a valid opaque token
 * (ADR-005). Password login exists only with {@code nexlify.auth.password-login.enabled} (else 404).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService auth;
    private final EmployeeService employees;

    public AuthController(AuthService auth, EmployeeService employees) {
        this.auth = auth;
        this.employees = employees;
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    /**
     * {@code codeVerifier} is the PKCE (RFC 7636) verifier; required when the authorization request carried a challenge.
     * {@code nonce} is the OIDC nonce of the authorization request; when present, users compares it with the ID token's
     * {@code nonce} claim (mismatch → 401 {@code AUTH_NONCE_MISMATCH}).
     */
    public record ExchangeCodeRequest(@NotBlank String code, @NotBlank String redirectUri,
                                      @Size(min = 43, max = 128) String codeVerifier,
                                      @Size(min = 22, max = 128) String nonce) {
    }

    public record RefreshRequest(@JsonProperty("refresh_token") @JsonAlias("refreshToken") @NotBlank String refreshToken) {
    }

    public record SetPasswordRequest(@NotBlank @Size(min = 8, max = 128) String password) {
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest body,
                               @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        return auth.login(body.email(), body.password(), ua);
    }

    @PostMapping("/exchange-code")
    public TokenResponse exchangeCode(@Valid @RequestBody ExchangeCodeRequest body,
                                      @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String ua) {
        return auth.exchangeCode(body.code(), body.redirectUri(), body.codeVerifier(), body.nonce(), ua);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest body) {
        return auth.refresh(body.refreshToken());
    }

    /** The frontend calls logout with GET (fire-and-forget); POST is kept for API clients. */
    @RequestMapping(value = "/logout", method = {org.springframework.web.bind.annotation.RequestMethod.GET,
            org.springframework.web.bind.annotation.RequestMethod.POST})
    public ResponseEntity<Void> logout() {
        auth.logout(TenantContext.current().orElse(null), currentJwt().orElse(null));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public AuthUser me() {
        return auth.me(TenantContext.require().userId());
    }

    @GetMapping("/sessions")
    @PreAuthorize("isAuthenticated()")
    public List<UserSessionDto> sessions() {
        return auth.sessionsOf(TenantContext.require().userId(),
                currentJwt().map(j -> j.getClaimAsString("sid")).orElse(null));
    }

    @GetMapping("/invitations/{token}")
    public InvitationInfo invitation(@PathVariable String token) {
        return employees.invitation(token);
    }

    @PostMapping("/invitations/{token}/password")
    public Map<String, Boolean> setPassword(@PathVariable String token, @Valid @RequestBody SetPasswordRequest body) {
        employees.acceptInvitation(token, body.password());
        return Map.of("ok", true);
    }

    /** The verified access token of the request (set by the commons resource server). */
    static Optional<Jwt> currentJwt() {
        return SecurityContextHolder.getContext().getAuthentication() instanceof GatewayAuthenticationToken token
                ? token.jwt() : Optional.empty();
    }
}
