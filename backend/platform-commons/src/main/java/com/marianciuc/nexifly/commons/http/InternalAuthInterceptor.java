package com.marianciuc.nexifly.commons.http;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.ClassUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Service-to-service authentication (ADR-005). Always sets {@code X-Correlation-Id} and replaces any
 * {@code Authorization} header:
 * <ul>
 *   <li>{@link Mode#PROPAGATE} (default): inside an HTTP request the caller's verified bearer JWT is forwarded, so
 *       the receiver sees the same user. Inside a request without a caller token (public endpoint) no token is
 *       sent - an anonymous caller never borrows the system identity. Outside a request (Kafka consumers,
 *       schedulers, saga timeouts) the {@code nexlify-internal} client-credentials token is used.</li>
 *   <li>{@link Mode#SYSTEM}: always the {@code nexlify-internal} token (role {@code SYSTEM_INTERNAL}), e.g. for
 *       calls that carry {@code X-Acting-Company-Id}.</li>
 * </ul>
 */
public class InternalAuthInterceptor implements ClientHttpRequestInterceptor {

    public enum Mode { PROPAGATE, SYSTEM }

    private static final boolean SECURITY_PRESENT = ClassUtils.isPresent(
            "org.springframework.security.core.context.SecurityContextHolder",
            InternalAuthInterceptor.class.getClassLoader());

    private final InternalTokenProvider tokens;
    private final Mode mode;

    public InternalAuthInterceptor(InternalTokenProvider tokens, Mode mode) {
        this.tokens = Objects.requireNonNull(tokens, "tokens");
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    public Mode mode() {
        return mode;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        HttpHeaders headers = request.getHeaders();
        headers.set(CorrelationId.HEADER, CorrelationId.currentOrNew().toString());
        boolean system = false;
        String bearer;
        if (mode == Mode.SYSTEM) {
            bearer = tokens.accessToken();
            system = true;
        } else {
            Optional<String> caller = callerBearer();
            if (caller.isPresent()) {
                bearer = caller.get();
            } else if (RequestContextHolder.getRequestAttributes() == null) {
                bearer = tokens.accessToken();
                system = true;
            } else {
                bearer = null;
            }
        }
        if (bearer == null) {
            headers.remove(HttpHeaders.AUTHORIZATION);
        } else {
            headers.setBearerAuth(bearer);
        }
        ClientHttpResponse response = execution.execute(request, body);
        if (system && response.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
            tokens.invalidate();
        }
        return response;
    }

    /** Bearer token of the current caller: the verified JWT of the authentication, else the request's header. */
    static Optional<String> callerBearer() {
        if (SECURITY_PRESENT) {
            Optional<String> fromAuthentication = SecurityToken.current();
            if (fromAuthentication.isPresent()) {
                return fromAuthentication;
            }
            if (!SecurityToken.authenticated()) {
                return Optional.empty();
            }
        }
        // Authenticated, but the authentication was derived (e.g. an acting-company copy without the Jwt): the
        // request's own Authorization header is the token that authenticated it.
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            String header = servlet.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7) && header.length() > 7) {
                return Optional.of(header.substring(7).trim());
            }
        }
        return Optional.empty();
    }

    private static final class SecurityToken {

        static Optional<String> current() {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth instanceof com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken gateway) {
                return gateway.jwt().map(org.springframework.security.oauth2.jwt.Jwt::getTokenValue);
            }
            if (auth instanceof org.springframework.security.oauth2.server.resource.authentication
                    .AbstractOAuth2TokenAuthenticationToken<?> oauth) {
                return Optional.of(oauth.getToken().getTokenValue());
            }
            return Optional.empty();
        }

        static boolean authenticated() {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            return auth != null && auth.isAuthenticated()
                    && !(auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
        }
    }
}
