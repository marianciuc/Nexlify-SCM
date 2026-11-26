package com.marianciuc.nexifly.commons.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.commons.security.GatewayHeaders;
import com.marianciuc.nexifly.commons.security.InternalAuthSigner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class InternalAuthInterceptorTest {

    private static final long NOW = 1_700_000_000L;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
    private static final String SECRET = "test-secret";

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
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
    void outsideRequestSignsSystemIdentityAndReplacesForgedSignature() {
        Setup s = setup(new InternalAuthInterceptor(SECRET, false, CLOCK));
        String expected = InternalAuthSigner.sign(SECRET, InternalAuthInterceptor.SYSTEM_USER_ID, null,
                "SYSTEM_INTERNAL", null, NOW);
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header(GatewayHeaders.USER_ID, InternalAuthInterceptor.SYSTEM_USER_ID))
                .andExpect(header(GatewayHeaders.USER_ROLES, "SYSTEM_INTERNAL"))
                .andExpect(headerDoesNotExist(GatewayHeaders.TENANT_ID))
                .andExpect(headerDoesNotExist(GatewayHeaders.COMPANY_CAPABILITIES))
                .andExpect(header(GatewayHeaders.INTERNAL_AUTH, expected))
                .andExpect(header(CorrelationId.HEADER, org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")))
                .andRespond(withSuccess());

        s.client().get().uri("/stock")
                .header(GatewayHeaders.INTERNAL_AUTH, "v1.1.forged")
                .header(GatewayHeaders.TENANT_ID, UUID.randomUUID().toString())
                .retrieve().toBodilessEntity();
        s.server().verify();
    }

    @Test
    void insideRequestPropagatesCurrentUserSignedAndCorrelationId() {
        UUID user = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        CurrentUser current = new CurrentUser(user, company, Set.of("PURCHASER", "COMPANY_ADMIN"), Set.of("BUY"));
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(current,
                List.of(new SimpleGrantedAuthority("ROLE_PURCHASER"))));
        UUID correlation = UUID.randomUUID();
        MDC.put(CorrelationId.MDC_KEY, correlation.toString());

        Setup s = setup(new InternalAuthInterceptor(SECRET, false, CLOCK));
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header(GatewayHeaders.USER_ID, user.toString()))
                .andExpect(header(GatewayHeaders.TENANT_ID, company.toString()))
                .andExpect(header(GatewayHeaders.USER_ROLES, "COMPANY_ADMIN,PURCHASER"))
                .andExpect(header(GatewayHeaders.COMPANY_CAPABILITIES, "BUY"))
                .andExpect(header(CorrelationId.HEADER, correlation.toString()))
                .andExpect(header(GatewayHeaders.INTERNAL_AUTH, InternalAuthSigner.sign(SECRET, user.toString(),
                        company.toString(), "COMPANY_ADMIN,PURCHASER", "BUY", NOW)))
                .andRespond(withSuccess());

        s.client().get().uri("/stock").retrieve().toBodilessEntity();
        s.server().verify();
    }

    @Test
    void withoutSecretUnderOptOutSendsUnsignedIdentity() {
        InternalAuthInterceptor interceptor = new InternalAuthInterceptor("", true, CLOCK);
        assertThat(interceptor.isSigning()).isFalse();
        Setup s = setup(interceptor);
        s.server().expect(requestTo("http://inventory/stock"))
                .andExpect(header(GatewayHeaders.USER_ID, InternalAuthInterceptor.SYSTEM_USER_ID))
                .andExpect(header(GatewayHeaders.USER_ROLES, "SYSTEM_INTERNAL"))
                .andExpect(headerDoesNotExist(GatewayHeaders.INTERNAL_AUTH))
                .andRespond(withSuccess());

        s.client().get().uri("/stock").header(GatewayHeaders.INTERNAL_AUTH, "v1.1.stale")
                .retrieve().toBodilessEntity();
        s.server().verify();
    }

    @Test
    void withoutSecretAndWithoutOptOutCallsFailClosed() {
        Setup s = setup(new InternalAuthInterceptor(null, false, CLOCK));
        Throwable thrown = catchThrowable(() -> s.client().get().uri("/stock").retrieve().toBodilessEntity());
        assertThat(thrown).isNotNull();
        Throwable root = thrown;
        while (!(root instanceof IllegalStateException) && root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(IllegalStateException.class).hasMessageContaining("internal-secret");
    }
}
