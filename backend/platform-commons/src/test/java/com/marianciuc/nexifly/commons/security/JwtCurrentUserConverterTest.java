package com.marianciuc.nexifly.commons.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

class JwtCurrentUserConverterTest {

    private final JwtCurrentUserConverter converter = new JwtCurrentUserConverter();

    @Test
    void mapsEveryClaimOfTheContract() {
        UUID user = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        GatewayAuthenticationToken auth = converter.convert(TestJwts.decode(TestJwts.builder().userId(user)
                .companyId(company).roles("WAREHOUSE_SUPERVISOR", "WAREHOUSE_OPERATOR").capabilities("SELL")
                .email("supervisor@agropol.pl").build()));

        CurrentUser principal = auth.getPrincipal();
        assertThat(principal.userId()).isEqualTo(user);
        assertThat(principal.companyId()).isEqualTo(company);
        assertThat(principal.roles()).containsExactlyInAnyOrder("WAREHOUSE_SUPERVISOR", "WAREHOUSE_OPERATOR");
        assertThat(principal.capabilities()).containsExactly("SELL");
        assertThat(principal.email()).isEqualTo("supervisor@agropol.pl");
        assertThat(auth.getAuthorities()).extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_WAREHOUSE_SUPERVISOR", "ROLE_WAREHOUSE_OPERATOR");
        assertThat(auth.jwt()).isPresent();
        assertThat(auth.getName()).isEqualTo(user.toString());
    }

    @Test
    void ignoresKeycloakDefaultRolesAndAcceptsCsvCapabilities() {
        CurrentUser principal = converter.convert(TestJwts.decode(TestJwts.builder()
                .claim("realm_access", Map.of("roles", List.of("PURCHASER", "offline_access", "uma_authorization")))
                .claim("capabilities", "BUY, SELL").build())).getPrincipal();

        assertThat(principal.roles()).containsExactly("PURCHASER");
        assertThat(principal.capabilities()).containsExactlyInAnyOrder("BUY", "SELL");
        assertThat(principal.companyId()).isNull();
    }

    @Test
    void systemTokenCarriesTheServiceAccountIdentity() {
        CurrentUser principal = converter.convert(TestJwts.decode(TestJwts.system())).getPrincipal();

        assertThat(principal.userId()).isEqualTo(TestJwts.SYSTEM_USER_ID);
        assertThat(principal.companyId()).isEqualTo(TestJwts.SYSTEM_COMPANY_ID);
        assertThat(principal.hasRole(NexlifyClaims.SYSTEM_ROLE)).isTrue();
    }

    @Test
    void rejectsMissingOrMalformedIds() {
        assertThatThrownBy(() -> converter.convert(TestJwts.decode(TestJwts.builder().without("user_id").build())))
                .isInstanceOf(InvalidBearerTokenException.class);
        assertThatThrownBy(() -> converter.convert(TestJwts.decode(TestJwts.builder()
                .claim("company_id", "acme").build())))
                .isInstanceOf(InvalidBearerTokenException.class);
    }
}
