package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.users.config.UsersProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Back-channel calls to Keycloak: PKCE verifier on the code exchange (ADR-022) and RP logout. */
class KeycloakClientTest {

    private record Call(String path, Map<String, String> form) {
    }

    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private KeycloakClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/nexlify/protocol/openid-connect/token", ex -> {
            record(ex);
            String idToken = "x." + Base64.getUrlEncoder().withoutPadding()
                    .encodeToString("{\"email\":\"purchaser@baltyk.pl\"}".getBytes(StandardCharsets.UTF_8)) + ".y";
            respond(ex, 200, "{\"id_token\":\"" + idToken + "\",\"access_token\":\"at\",\"refresh_token\":\"rt\"}");
        });
        server.createContext("/realms/nexlify/protocol/openid-connect/logout", ex -> {
            record(ex);
            respond(ex, 204, null);
        });
        server.start();
        UsersProperties props = mock(UsersProperties.class);
        when(props.keycloak()).thenReturn(new UsersProperties.Keycloak(
                "http://127.0.0.1:" + server.getAddress().getPort(), "nexlify", "application-client", "secret"));
        client = new KeycloakClient(props, JsonMapper.builder().build());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void forwardsPkceVerifierOnCodeExchange() {
        KeycloakClient.SsoIdentity id = client.exchangeCode("c1", "http://localhost:3000/auth/callback", "v".repeat(43));

        assertThat(id.email()).isEqualTo("purchaser@baltyk.pl");
        assertThat(id.refreshToken()).isEqualTo("rt");
        assertThat(calls).singleElement().satisfies(c -> assertThat(c.form())
                .containsEntry("grant_type", "authorization_code")
                .containsEntry("code", "c1")
                .containsEntry("code_verifier", "v".repeat(43)));
    }

    @Test
    void omitsVerifierWhenAbsent() {
        client.exchangeCode("c1", "http://localhost:3000/auth/callback", null);

        assertThat(calls).singleElement().satisfies(c -> assertThat(c.form()).doesNotContainKey("code_verifier"));
    }

    @Test
    void logoutSendsKeycloakRefreshToken() {
        client.logout("kc-rt");

        assertThat(calls).singleElement().satisfies(c -> {
            assertThat(c.path()).endsWith("/logout");
            assertThat(c.form()).containsEntry("refresh_token", "kc-rt").containsEntry("client_id", "application-client");
        });
    }

    @Test
    void logoutWithoutSsoSessionDoesNothing() {
        client.logout(null);

        assertThat(calls).isEmpty();
    }

    @Test
    void logoutFailureIsNotSurfaced() {
        server.stop(0);

        assertThatCode(() -> client.logout("kc-rt")).doesNotThrowAnyException();
    }

    private void record(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> form = body.isEmpty() ? Map.of() : java.util.Arrays.stream(body.split("&"))
                .map(kv -> kv.split("=", 2))
                .collect(Collectors.toMap(kv -> URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv -> kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : ""));
        calls.add(new Call(ex.getRequestURI().getPath(), form));
    }

    private static void respond(HttpExchange ex, int status, String json) throws IOException {
        if (json == null) {
            ex.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }
}
