package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.billing.ksef.KsefGateway;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import com.marianciuc.nexifly.billing.ksef.KsefSettingsService;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer;
import com.marianciuc.nexifly.billing.ksef.KsefStubServer.Reply;
import com.marianciuc.nexifly.billing.ksef.KsefTokenCache;
import com.marianciuc.nexifly.billing.ksef.TestNips;
import com.marianciuc.nexifly.billing.ksef.http.HttpKsefGateway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * The connection check with {@code billing.ksef.mode=test} against the loopback {@link KsefStubServer} (allowed only
 * with {@code allow-fake}): the real HTTP client signs in, and a refused sign-in is a 200 result with a code.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"billing.ksef.mode=test", "billing.ksef.allow-fake=true",
        "logging.level.com.marianciuc=DEBUG"})
class KsefConnectionTestStubIT extends DirectInvoiceItBase {

    static final String MASTER_KEY = KsefSettingsIT.randomKey();
    static final KsefStubServer STUB = new KsefStubServer();

    @DynamicPropertySource
    static void ksef(DynamicPropertyRegistry r) {
        r.add("billing.ksef.master-key", () -> MASTER_KEY);
        r.add("billing.ksef.base-url", () -> STUB.baseUrl().toString());
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Autowired KsefGateway gateway;
    @Autowired KsefTokenCache tokens;
    @Autowired KsefSettingsService settings;

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    ResultActions check() throws Exception {
        return mvc.perform(as(post(BASE + "/ksef/settings/test"), seller, "COMPANY_ADMIN"));
    }

    void put(String json) throws Exception {
        mvc.perform(as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(BASE + "/ksef/settings"),
                seller, "COMPANY_ADMIN").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk());
    }

    Map<String, Object> stored() {
        return jdbc.queryForMap("SELECT * FROM ksef_settings WHERE company_id = ?", seller);
    }

    @Test
    void testConnectionSignsInAgainstTheStub(CapturedOutput output) throws Exception {
        assertThat(gateway).isInstanceOf(HttpKsefGateway.class);
        String nip = TestNips.random();
        put("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\"" + nip + "\"}");

        JsonNode result = body(check().andExpect(status().isOk()));

        assertThat(result.get("ok").asBoolean()).isTrue();
        assertThat(result.get("code").asString()).isEqualTo("OK");
        assertThat(result.get("message").asString()).contains(nip);
        assertThat(STUB.paths()).containsSubsequence("POST /auth/challenge", "POST /auth/xades-signature",
                "POST /auth/token/redeem");
        assertThat(STUB.requests("POST", "/sessions/online")).isEmpty(); // sign-in only
        assertThat(stored().get("last_check_ok")).isEqualTo(true);
        String log = output.getAll();
        for (String token : STUB.accessTokens()) {
            assertThat(log).doesNotContain(token);
            assertThat(result.toString()).doesNotContain(token);
        }
        for (String token : STUB.refreshTokens()) {
            assertThat(log).doesNotContain(token);
        }
        for (String token : STUB.authTokens().values()) {
            assertThat(log).doesNotContain(token);
        }
        for (String challenge : STUB.challenges()) {
            assertThat(log).doesNotContain(challenge);
        }
    }

    @Test
    void failedLoginIs200WithCodeAndMessage() throws Exception {
        put("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\"" + TestNips.random() + "\"}");
        STUB.script("POST", "/auth/xades-signature", Reply.problem(401, "{\"title\":\"Unauthorized\",\"status\":401,"
                + "\"detail\":\"Podpis nieprawidłowy\"}"));

        JsonNode result = body(check().andExpect(status().isOk()));

        assertThat(result.get("ok").asBoolean()).isFalse();
        assertThat(result.get("code").asString()).isEqualTo("KSEF_UNAUTHORIZED");
        assertThat(result.get("message").asString()).contains("Podpis nieprawidłowy").hasSizeLessThanOrEqualTo(512);
        Map<String, Object> row = stored();
        assertThat(row.get("last_check_ok")).isEqualTo(false);
        assertThat(row.get("last_check_message")).isEqualTo(result.get("message").asString());

        // unreachable / busy: a transient failure is a result too
        STUB.script("POST", "/auth/challenge", Reply.problem(503, "{\"title\":\"Unavailable\"}"));
        JsonNode busy = body(check().andExpect(status().isOk()));
        assertThat(busy.get("ok").asBoolean()).isFalse();
        assertThat(busy.get("code").asString()).isEqualTo("KSEF_SERVER_ERROR");

        // and a later success replaces it
        assertThat(body(check().andExpect(status().isOk())).get("ok").asBoolean()).isTrue();
        assertThat(stored().get("last_check_ok")).isEqualTo(true);
    }

    @Test
    void changingTheContextNipEvictsTheCachedToken() throws Exception {
        put("{\"enabled\":true,\"acknowledgeSharedEnvironment\":true,\"contextNip\":\"" + TestNips.random() + "\"}");
        AtomicInteger logins = new AtomicInteger();
        AccessToken first = tokens.token(seller, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(settings.credentials(seller));
        });
        assertThat(tokens.token(seller, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(settings.credentials(seller));
        })).isSameAs(first);

        put("{\"contextNip\":\"" + TestNips.random() + "\"}");
        AccessToken second = tokens.token(seller, () -> {
            logins.incrementAndGet();
            return gateway.authenticate(settings.credentials(seller));
        });

        assertThat(logins).hasValue(2);
        assertThat(second.token()).isNotEqualTo(first.token());
    }
}
