package com.marianciuc.nexifly.commons.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Bearer propagation inside a request, client-credentials system token outside one (ADR-005). */
class InternalAuthInterceptorTest {

    private HttpServer keycloak;
    private final AtomicInteger tokenCalls = new AtomicInteger();
    private volatile String lastTokenForm;
    private InternalTokenProvider tokens;

    @BeforeEach
    void startKeycloakStub() throws IOException {
        keycloak = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keycloak.createContext("/realms/nexlify/protocol/openid-connect/token", ex -> {
            lastTokenForm = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = ("{\"access_token\":\"system-" + tokenCalls.incrementAndGet()
                    + "\",\"expires_in\":300,\"token_type\":\"Bearer\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        keycloak.start();
        tokens = provider("internal-secret");
    }

    private InternalTokenProvider provider(String secret) {
        return new InternalTokenProvider(new InternalTokenProperties("nexlify-internal", secret,
                "http://127.0.0.1:" + keycloak.getAddress().getPort() + "/realms/nexlify/protocol/openid-connect/token",
                Duration.ofSeconds(30)), Clock.systemUTC());
    }

    @AfterEach
    void clear() {
        keycloak.stop(0);
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        MDC.clear();
    }

    private record Setup(RestClient client, MockRestServiceServer server) {
    }

    private static Setup setup(InternalAuthInterceptor interceptor) {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory").requestInterceptor(interceptor);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Setup(builder.build(), server);
    }

    @Test
    void outsideRequestUsesCachedClientCredentialsToken() {
        Setup s = setup(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE));
        for (int i = 0; i < 2; i++) {
            s.server().expect(requestTo("http://inventory/stock"))
                    .andExpect(header("Authorization", "Bearer system-1"))
                    .andExpect(header(CorrelationId.HEADER, org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")))
                    .andRespond(withSuccess());
        }

        s.client().get().uri("/stock").header("Authorization", "Bearer forged").retrieve().toBodilessEntity();
        s.client().get().uri("/stock").retrieve().toBodilessEntity();

        s.server().verify();
        assertThat(tokenCalls).hasValue(1);
        assertThat(lastTokenForm).contains("grant_type=client_credentials", "client_id=nexlify-internal",
                "client_secret=internal-secret");
    }

    @Test
    void insideRequestPropagatesTheCallersJwtAndCorrelationId() {
        String jwt = TestJwts.token(UUID.randomUUID(), UUID.randomUUID(), List.of("PURCHASER"), List.of("BUY"));
        SecurityContextHolder.getContext().setAuthentication(
                new com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter().convert(TestJwts.decode(jwt)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        UUID correlation = UUID.randomUUID();
        MDC.put(CorrelationId.MDC_KEY, correlation.toString());

        Setup s = setup(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header("Authorization", "Bearer " + jwt))
                .andExpect(header(CorrelationId.HEADER, correlation.toString()))
                .andRespond(withSuccess());

        s.client().get().uri("/stock").retrieve().toBodilessEntity();
        s.server().verify();
        assertThat(tokenCalls).hasValue(0);
    }

    @Test
    void derivedAuthenticationFallsBackToTheRequestHeader() {
        // e.g. the acting-company filters replace the authentication with a copy that has no Jwt
        CurrentUser acting = new CurrentUser(TestJwts.SYSTEM_USER_ID, UUID.randomUUID(), Set.of("SYSTEM_INTERNAL"), Set.of());
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(acting,
                List.of(new SimpleGrantedAuthority("ROLE_SYSTEM_INTERNAL"))));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer incoming-system-jwt");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Setup s = setup(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header("Authorization", "Bearer incoming-system-jwt"))
                .andRespond(withSuccess());

        s.client().get().uri("/stock").retrieve().toBodilessEntity();
        s.server().verify();
    }

    @Test
    void anonymousRequestNeverBorrowsTheSystemIdentity() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        Setup s = setup(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.PROPAGATE));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess());

        s.client().get().uri("/stock").header("Authorization", "Bearer client-supplied").retrieve().toBodilessEntity();
        s.server().verify();
        assertThat(tokenCalls).hasValue(0);
    }

    @Test
    void systemModeAlwaysUsesTheServiceAccountAndRenewsAfter401() {
        String jwt = TestJwts.token(UUID.randomUUID(), UUID.randomUUID(), List.of("PURCHASER"), List.of("BUY"));
        SecurityContextHolder.getContext().setAuthentication(
                new com.marianciuc.nexifly.commons.security.JwtCurrentUserConverter().convert(TestJwts.decode(jwt)));
        Setup s = setup(new InternalAuthInterceptor(tokens, InternalAuthInterceptor.Mode.SYSTEM));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header("Authorization", "Bearer system-1"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header("Authorization", "Bearer system-2"))
                .andRespond(withSuccess());

        catchThrowable(() -> s.client().get().uri("/stock").retrieve().toBodilessEntity());
        s.client().get().uri("/stock").retrieve().toBodilessEntity();
        s.server().verify();
    }

    @Test
    void withoutClientSecretSystemCallsFailClosed() {
        Setup s = setup(new InternalAuthInterceptor(provider(""), InternalAuthInterceptor.Mode.PROPAGATE));
        Throwable thrown = catchThrowable(() -> s.client().get().uri("/stock").retrieve().toBodilessEntity());
        Throwable root = thrown;
        while (root != null && !(root instanceof IllegalStateException) && root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NEXLIFY_INTERNAL_CLIENT_SECRET");
    }
}
