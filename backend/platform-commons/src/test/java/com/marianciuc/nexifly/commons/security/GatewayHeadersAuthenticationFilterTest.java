package com.marianciuc.nexifly.commons.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class GatewayHeadersAuthenticationFilterTest {

    private static final String SECRET = "test-secret";
    private static final long NOW = 1_700_000_000L;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);

    private final AtomicReference<Authentication> seen = new AtomicReference<>();
    private final AtomicBoolean chainCalled = new AtomicBoolean();
    private final FilterChain capture = (req, res) -> {
        chainCalled.set(true);
        seen.set(SecurityContextHolder.getContext().getAuthentication());
    };

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest request(UUID user, UUID company) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(GatewayHeaders.USER_ID, user.toString());
        request.addHeader(GatewayHeaders.TENANT_ID, company.toString());
        request.addHeader(GatewayHeaders.USER_ROLES, "PURCHASER,ROLE_COMPANY_ADMIN");
        request.addHeader(GatewayHeaders.COMPANY_CAPABILITIES, "buy, SELL");
        return request;
    }

    private static void sign(MockHttpServletRequest request, long epochSeconds) {
        request.addHeader(GatewayHeaders.INTERNAL_AUTH, InternalAuthSigner.sign(SECRET,
                request.getHeader(GatewayHeaders.USER_ID), request.getHeader(GatewayHeaders.TENANT_ID),
                request.getHeader(GatewayHeaders.USER_ROLES), request.getHeader(GatewayHeaders.COMPANY_CAPABILITIES),
                epochSeconds));
    }

    private static GatewayHeadersAuthenticationFilter signedFilter() {
        return new GatewayHeadersAuthenticationFilter(SECRET, CLOCK);
    }

    private void assertRejected(MockHttpServletResponse response) throws Exception {
        assertThat(chainCalled).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(MediaType.parseMediaType(response.getContentType())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.getContentAsString()).contains("\"code\":\"UNAUTHENTICATED\"").contains("\"status\":401");
    }

    @Test
    void signerMatchesGatewayTestVector() {
        assertThat(InternalAuthSigner.sign("test-secret", "11111111-1111-1111-1111-111111111111",
                "00000000-0000-0000-0000-000000000010", "PURCHASER", "BUY", 1_700_000_000L))
                .isEqualTo("v1.1700000000.5XxeNbZn_QMDnfmElhIR8LR6qCQ-2hRCX-GqyWSmcRw");
    }

    @Test
    void insecureModeBuildsAuthenticationWithRoleAuthoritiesAndCapabilities() throws Exception {
        UUID user = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        GatewayHeadersAuthenticationFilter.insecure()
                .doFilter(request(user, company), new MockHttpServletResponse(), capture);

        Authentication auth = seen.get();
        assertThat(auth).isInstanceOf(GatewayAuthenticationToken.class);
        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_PURCHASER", "ROLE_COMPANY_ADMIN");
        CurrentUser principal = (CurrentUser) auth.getPrincipal();
        assertThat(principal.userId()).isEqualTo(user);
        assertThat(principal.companyId()).isEqualTo(company);
        assertThat(principal.capabilities()).containsExactlyInAnyOrder("BUY", "SELL");
    }

    @Test
    void signedModeRequiresNonBlankSecret() {
        assertThatThrownBy(() -> new GatewayHeadersAuthenticationFilter(" ", CLOCK))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void correctSignatureAuthenticates() throws Exception {
        UUID user = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        MockHttpServletRequest request = request(user, company);
        sign(request, NOW - 59);
        signedFilter().doFilter(request, new MockHttpServletResponse(), capture);

        assertThat(seen.get()).isInstanceOf(GatewayAuthenticationToken.class);
        CurrentUser principal = (CurrentUser) seen.get().getPrincipal();
        assertThat(principal.userId()).isEqualTo(user);
        assertThat(principal.companyId()).isEqualTo(company);
        assertThat(principal.roles()).containsExactlyInAnyOrder("PURCHASER", "COMPANY_ADMIN");
    }

    @Test
    void missingSignatureIs401() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(request(UUID.randomUUID(), UUID.randomUUID()), response, capture);
        assertRejected(response);
    }

    @Test
    void wrongSignatureIs401() throws Exception {
        MockHttpServletRequest request = request(UUID.randomUUID(), UUID.randomUUID());
        request.addHeader(GatewayHeaders.INTERNAL_AUTH, "v1." + NOW + ".5XxeNbZn_QMDnfmElhIR8LR6qCQ-2hRCX-GqyWSmcRw");
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(request, response, capture);
        assertRejected(response);
    }

    @Test
    void signatureOverOtherRolesIs401() throws Exception {
        MockHttpServletRequest request = request(UUID.randomUUID(), UUID.randomUUID());
        sign(request, NOW);
        request.removeHeader(GatewayHeaders.USER_ROLES);
        request.addHeader(GatewayHeaders.USER_ROLES, "PLATFORM_ADMIN");
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(request, response, capture);
        assertRejected(response);
    }

    @Test
    void staleSignatureIs401() throws Exception {
        MockHttpServletRequest request = request(UUID.randomUUID(), UUID.randomUUID());
        sign(request, NOW - 61);
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(request, response, capture);
        assertRejected(response);

        chainCalled.set(false);
        MockHttpServletRequest future = request(UUID.randomUUID(), UUID.randomUUID());
        sign(future, NOW + 61);
        MockHttpServletResponse futureResponse = new MockHttpServletResponse();
        signedFilter().doFilter(future, futureResponse, capture);
        assertRejected(futureResponse);
    }

    @Test
    void tenantHeaderAloneStillNeedsSignature() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(GatewayHeaders.TENANT_ID, UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(request, response, capture);
        assertRejected(response);
    }

    @Test
    void noIdentityHeadersStayAnonymous() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        signedFilter().doFilter(new MockHttpServletRequest("GET", "/public"), response, capture);
        assertThat(chainCalled).isTrue();
        assertThat(seen.get()).isNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }
}
