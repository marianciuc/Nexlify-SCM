package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.auth.TokenIntrospectionService.Introspection;
import org.junit.jupiter.api.Test;

/** vault 31 §5: the answer comes from the verified session JWT; anything else is {@code active:false}. */
class TokenIntrospectionServiceTest {

    private final SessionStore sessions = mock(SessionStore.class);
    private final TokenIntrospectionService service = new TokenIntrospectionService(sessions, TestJwts.decoder());

    private static final UUID USER = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();

    private static SessionData session(String jwt) {
        return new SessionData("s1", UUID.randomUUID(), "spoofed@x.pl", "A", "B", UUID.randomUUID(), "X",
                List.of("PLATFORM_ADMIN"), List.of(), List.of(), "PROD", jwt, "web", null, "sid");
    }

    @Test
    void activeTokenAnswersWithTheVerifiedClaimsNotTheSessionFields() {
        String jwt = TestJwts.builder().userId(USER).companyId(COMPANY).roles(List.of("PURCHASER", "FINANCE"))
                .email("joanna@baltyk.pl").build();
        when(sessions.byAccessToken("opq_acc_1")).thenReturn(Optional.of(session(jwt)));

        Introspection i = service.introspect("Bearer opq_acc_1");

        assertThat(i.active()).isTrue();
        assertThat(i.sub()).isEqualTo(USER);
        assertThat(i.companyId()).isEqualTo(COMPANY);
        assertThat(i.roles()).containsExactly("FINANCE", "PURCHASER");
        assertThat(i.email()).isEqualTo("joanna@baltyk.pl");
        assertThat(i.exp()).isPositive();
    }

    @Test
    void unknownForgedOrBrokenSessionsAreInactive() {
        when(sessions.byAccessToken("opq_acc_none")).thenReturn(Optional.empty());
        when(sessions.byAccessToken("opq_acc_nojwt")).thenReturn(Optional.of(session("")));
        String foreign = TestJwts.builder().userId(USER).companyId(COMPANY).roles(List.of("PURCHASER")).build();
        when(sessions.byAccessToken("opq_acc_forged")).thenReturn(Optional.of(session(foreign + "x")));
        when(sessions.byAccessToken("opq_acc_broken")).thenThrow(new IllegalStateException("redis down"));

        assertThat(service.introspect("opq_acc_none").active()).isFalse();
        assertThat(service.introspect("opq_acc_nojwt").active()).isFalse();
        assertThat(service.introspect("opq_acc_forged").active()).isFalse();
        assertThat(service.introspect("opq_acc_broken").active()).isFalse();
        assertThat(service.introspect(null)).isEqualTo(Introspection.INACTIVE);
    }
}
