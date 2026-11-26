package com.marianciuc.nexifly.commons.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.web.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Builds a {@link GatewayAuthenticationToken} from the gateway identity headers so that
 * {@code @PreAuthorize("hasRole('PURCHASER')")} and {@code TenantContext} work. Added to every
 * {@code SecurityFilterChain} by a {@code Customizer<HttpSecurity>} bean (before the anonymous filter).
 *
 * <p>Fail-closed: in the normal ({@linkplain #GatewayHeadersAuthenticationFilter(String, Clock) signed}) mode a
 * request carrying any identity header must also carry a valid, fresh {@code X-Internal-Auth} signature
 * ({@link InternalAuthSigner}); otherwise it is answered with 401 {@code UNAUTHENTICATED} and the chain stops.
 * Requests without identity headers stay anonymous. A valid signature over malformed ids also leaves the request
 * anonymous. The {@linkplain #insecure() insecure} mode trusts the headers as is and exists for local
 * development and tests only.
 */
public class GatewayHeadersAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(GatewayHeadersAuthenticationFilter.class);
    static final String MDC_COMPANY_ID = "companyId";
    static final String MDC_USER_ID = "userId";
    /** Maximum accepted distance between the signature timestamp and the local clock. */
    public static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(60);

    private final String internalSecret;
    private final Clock clock;
    private final SecurityContextHolderStrategy strategy = SecurityContextHolder.getContextHolderStrategy();

    /**
     * Signed mode.
     *
     * @param internalSecret shared HMAC secret (same as the gateway's); must not be blank
     * @param clock          clock used for the freshness check
     */
    public GatewayHeadersAuthenticationFilter(String internalSecret, Clock clock) {
        if (internalSecret == null || internalSecret.isBlank()) {
            throw new IllegalArgumentException("internalSecret must not be blank; use insecure() for local dev");
        }
        this.internalSecret = internalSecret;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private GatewayHeadersAuthenticationFilter() {
        this.internalSecret = null;
        this.clock = null;
    }

    /** Trusts identity headers without a signature. Local development and tests only. */
    public static GatewayHeadersAuthenticationFilter insecure() {
        return new GatewayHeadersAuthenticationFilter();
    }

    public boolean isInsecure() {
        return internalSecret == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean bound = false;
        if (hasIdentityHeaders(request) && strategy.getContext().getAuthentication() == null) {
            if (!isInsecure() && !validSignature(request)) {
                log.warn("Rejecting gateway identity headers on {} {}: {} missing, invalid or stale",
                        request.getMethod(), request.getRequestURI(), GatewayHeaders.INTERNAL_AUTH);
                ProblemResponses.write(request, response, HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHENTICATED,
                        "Identity headers are not signed by the gateway");
                return;
            }
            String rawUserId = request.getHeader(GatewayHeaders.USER_ID);
            if (rawUserId != null && !rawUserId.isBlank()) {
                try {
                    CurrentUser user = parse(rawUserId, request);
                    SecurityContext context = strategy.createEmptyContext();
                    context.setAuthentication(new GatewayAuthenticationToken(user, authorities(user)));
                    strategy.setContext(context);
                    MDC.put(MDC_USER_ID, user.userId().toString());
                    if (user.companyId() != null) {
                        MDC.put(MDC_COMPANY_ID, user.companyId().toString());
                    }
                    bound = true;
                } catch (IllegalArgumentException e) {
                    log.warn("Ignoring malformed gateway identity headers: {}", e.getMessage());
                }
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            if (bound) {
                MDC.remove(MDC_USER_ID);
                MDC.remove(MDC_COMPANY_ID);
            }
        }
    }

    private static boolean hasIdentityHeaders(HttpServletRequest request) {
        return present(request, GatewayHeaders.USER_ID) || present(request, GatewayHeaders.TENANT_ID)
                || present(request, GatewayHeaders.USER_ROLES) || present(request, GatewayHeaders.COMPANY_CAPABILITIES);
    }

    private static boolean present(HttpServletRequest request, String header) {
        String value = request.getHeader(header);
        return value != null && !value.isBlank();
    }

    boolean validSignature(HttpServletRequest request) {
        String presented = request.getHeader(GatewayHeaders.INTERNAL_AUTH);
        if (presented == null) {
            return false;
        }
        String[] parts = presented.split("\\.", -1);
        if (parts.length != 3 || !InternalAuthSigner.VERSION.equals(parts[0])) {
            return false;
        }
        long epochSeconds;
        try {
            epochSeconds = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        long now = clock.instant().getEpochSecond();
        if (Math.abs(now - epochSeconds) > MAX_CLOCK_SKEW.toSeconds()) {
            return false;
        }
        String expected = InternalAuthSigner.sign(internalSecret,
                request.getHeader(GatewayHeaders.USER_ID), request.getHeader(GatewayHeaders.TENANT_ID),
                request.getHeader(GatewayHeaders.USER_ROLES), request.getHeader(GatewayHeaders.COMPANY_CAPABILITIES),
                epochSeconds);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }

    static CurrentUser parse(String rawUserId, HttpServletRequest request) {
        UUID userId = UUID.fromString(rawUserId.trim());
        String rawTenant = request.getHeader(GatewayHeaders.TENANT_ID);
        UUID companyId = rawTenant == null || rawTenant.isBlank() ? null : UUID.fromString(rawTenant.trim());
        Set<String> roles = csv(request.getHeader(GatewayHeaders.USER_ROLES)).stream()
                .map(r -> r.startsWith("ROLE_") ? r.substring(5) : r)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> caps = new LinkedHashSet<>(csv(request.getHeader(GatewayHeaders.COMPANY_CAPABILITIES)));
        return new CurrentUser(userId, companyId, roles, caps);
    }

    private static List<String> csv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toUpperCase(Locale.ROOT))
                .toList();
    }

    private static List<GrantedAuthority> authorities(CurrentUser user) {
        return user.roles().stream()
                .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
    }
}
