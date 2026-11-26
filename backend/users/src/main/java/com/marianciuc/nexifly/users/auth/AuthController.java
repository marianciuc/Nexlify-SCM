package com.marianciuc.nexifly.users.auth;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.users.company.EmployeeService;
import com.marianciuc.nexifly.users.company.dto.InvitationInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/auth} (map §2, §1.6). Login, exchange-code, refresh and the invitation endpoints are public at the
 * gateway; {@code me}, {@code sessions} need the identity the gateway injects when a valid token is sent.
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

    /** {@code codeVerifier} is the PKCE (RFC 7636) verifier; required when the authorization request carried a challenge. */
    public record ExchangeCodeRequest(@NotBlank String code, @NotBlank String redirectUri,
                                      @Size(min = 43, max = 128) String codeVerifier) {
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
        return auth.exchangeCode(body.code(), body.redirectUri(), body.codeVerifier(), ua);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest body) {
        return auth.refresh(body.refreshToken());
    }

    /** The frontend calls logout with GET (fire-and-forget); POST is kept for API clients. */
    @RequestMapping(value = "/logout", method = {org.springframework.web.bind.annotation.RequestMethod.GET,
            org.springframework.web.bind.annotation.RequestMethod.POST})
    public ResponseEntity<Void> logout(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authz) {
        auth.logout(bearer(authz));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public AuthUser me(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authz) {
        return auth.me(bearer(authz), TenantContext.require().userId());
    }

    @GetMapping("/sessions")
    @PreAuthorize("isAuthenticated()")
    public List<UserSessionDto> sessions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authz) {
        return auth.sessionsOf(TenantContext.require().userId(), bearer(authz));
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

    static String bearer(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        return header.substring(7).trim();
    }
}
