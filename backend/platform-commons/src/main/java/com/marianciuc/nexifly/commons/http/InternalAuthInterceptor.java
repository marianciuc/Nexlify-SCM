package com.marianciuc.nexifly.commons.http;

import java.io.IOException;
import java.time.Clock;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.GatewayHeaders;
import com.marianciuc.nexifly.commons.security.InternalAuthSigner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.ClassUtils;

/**
 * Service-to-service identity propagation. Inside a request with a {@link CurrentUser} it forwards that user's
 * gateway headers; elsewhere (schedulers, Kafka consumers) it uses the {@linkplain #SYSTEM_USER_ID system identity}
 * with role {@value #SYSTEM_ROLE} (→ {@code ROLE_SYSTEM_INTERNAL} on the receiving side). Always sets
 * {@code X-Correlation-Id}. With a secret the headers are signed with {@link InternalAuthSigner} over the exact
 * values sent; any {@code X-Internal-Auth} already on the request is removed first. Without a secret the headers
 * go unsigned, which only receivers running with {@code nexlify.security.allow-insecure-dev=true} accept; if the
 * opt-out is off as well, every call fails fast with {@link IllegalStateException} (fail-closed).
 */
public class InternalAuthInterceptor implements ClientHttpRequestInterceptor {

    public static final String SYSTEM_USER_ID = "00000000-0000-0000-0000-00000000000b";
    public static final String SYSTEM_ROLE = "SYSTEM_INTERNAL";

    private static final boolean SECURITY_PRESENT = ClassUtils.isPresent(
            "org.springframework.security.core.context.SecurityContextHolder",
            InternalAuthInterceptor.class.getClassLoader());

    private final String secret;
    private final boolean allowUnsigned;
    private final Clock clock;

    /**
     * @param secret        shared HMAC secret; blank = send unsigned
     * @param allowUnsigned whether unsigned sending is allowed (the {@code allow-insecure-dev} opt-out)
     * @param clock         clock for the signature timestamp
     */
    public InternalAuthInterceptor(String secret, boolean allowUnsigned, Clock clock) {
        this.secret = secret == null || secret.isBlank() ? null : secret;
        this.allowUnsigned = allowUnsigned;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public boolean isSigning() {
        return secret != null;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        if (secret == null && !allowUnsigned) {
            throw new IllegalStateException("Internal HTTP call refused: no nexlify.security.internal-secret "
                    + "(NEXLIFY_INTERNAL_SECRET) configured and nexlify.security.allow-insecure-dev is not true");
        }
        HttpHeaders headers = request.getHeaders();
        headers.remove(GatewayHeaders.INTERNAL_AUTH);
        Optional<CurrentUser> user = SECURITY_PRESENT ? SecurityUser.current() : Optional.empty();

        String userId = user.map(u -> u.userId().toString()).orElse(SYSTEM_USER_ID);
        String tenantId = user.map(CurrentUser::companyId).map(Object::toString).orElse(null);
        String roles = user.map(u -> csv(u.roles())).orElse(SYSTEM_ROLE);
        String caps = user.map(u -> csv(u.capabilities())).orElse(null);

        set(headers, GatewayHeaders.USER_ID, userId);
        set(headers, GatewayHeaders.TENANT_ID, tenantId);
        set(headers, GatewayHeaders.USER_ROLES, roles);
        set(headers, GatewayHeaders.COMPANY_CAPABILITIES, caps);
        headers.set(CorrelationId.HEADER, CorrelationId.currentOrNew().toString());
        if (secret != null) {
            headers.set(GatewayHeaders.INTERNAL_AUTH, InternalAuthSigner.sign(secret,
                    headers.getFirst(GatewayHeaders.USER_ID), headers.getFirst(GatewayHeaders.TENANT_ID),
                    headers.getFirst(GatewayHeaders.USER_ROLES), headers.getFirst(GatewayHeaders.COMPANY_CAPABILITIES),
                    clock.instant().getEpochSecond()));
        }
        return execution.execute(request, body);
    }

    /** Sets or removes, so a stale caller-supplied value can never be sent next to a signature over another one. */
    private static void set(HttpHeaders headers, String name, String value) {
        if (value == null || value.isEmpty()) {
            headers.remove(name);
        } else {
            headers.set(name, value);
        }
    }

    private static String csv(Collection<String> values) {
        return String.join(",", new TreeSet<>(values));
    }

    private static final class SecurityUser {

        static Optional<CurrentUser> current() {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return auth != null && auth.getPrincipal() instanceof CurrentUser user ? Optional.of(user) : Optional.empty();
        }
    }
}
