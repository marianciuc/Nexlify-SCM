package com.marianciuc.nexifly.notification.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.notification.service.RecipientService;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

/**
 * IT-WS-01 at unit level: CONNECT needs an opaque token that users' introspection reports active (vault 31 §5; users
 * verifies the session JWT and answers with its claims, ADR-005); only /user/** may be subscribed (F-08).
 */
class StompAuthChannelInterceptorTest {

    static final String TOKEN = "opq_acc_test123";
    static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000010");

    final TokenIntrospectionClient introspection = mock(TokenIntrospectionClient.class);
    final RecipientService recipients = mock(RecipientService.class);
    final OpaqueTokenResolver resolver = new OpaqueTokenResolver(introspection);
    final StompAuthChannelInterceptor interceptor = new StompAuthChannelInterceptor(resolver, recipients);
    final MessageChannel channel = mock(MessageChannel.class);

    StompAuthChannelInterceptorTest() {
        when(introspection.introspect(anyString())).thenReturn(Optional.empty());
        when(introspection.introspect(TOKEN)).thenReturn(Optional.of(new TokenIntrospectionClient.Introspection(true,
                USER, COMPANY, List.of("PURCHASER"), Instant.now().plusSeconds(300).getEpochSecond(),
                "kupiec@baltyk.pl")));
    }

    private Message<byte[]> frame(StompCommand command, Map<String, String> nativeHeaders, String destination,
                                  StompPrincipal user) {
        StompHeaderAccessor a = StompHeaderAccessor.create(command);
        nativeHeaders.forEach(a::addNativeHeader);
        if (destination != null) {
            a.setDestination(destination);
        }
        if (user != null) {
            a.setUser(user);
        }
        a.setSessionAttributes(new HashMap<>());
        a.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], a.getMessageHeaders());
    }

    @Test
    void connectWithoutTokenIsRejected() {
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.CONNECT, Map.of(), null, null), channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void connectWithUnknownOrRawUserIdIsRejected() {
        Map<String, String> spoof = Map.of("X-User-Id", USER.toString(), "Authorization", "Bearer opq_acc_nope");
        assertThatThrownBy(() -> interceptor.preSend(frame(StompCommand.CONNECT, spoof, null, null), channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void connectWithValidOpaqueTokenSetsPrincipalAndRegistersRecipient() {
        Message<?> out = interceptor.preSend(
                frame(StompCommand.CONNECT, Map.of("Authorization", "Bearer " + TOKEN), null, null), channel);
        StompHeaderAccessor a = StompHeaderAccessor.wrap(out);
        assertThat(a.getUser()).isInstanceOfSatisfying(StompPrincipal.class, p -> {
            assertThat(p.getName()).isEqualTo(USER.toString());
            assertThat(p.companyId()).isEqualTo(COMPANY);
            assertThat(p.roles()).containsExactly("PURCHASER");
            assertThat(p.email()).isEqualTo("kupiec@baltyk.pl");
        });
        verify(recipients).touch(eq(USER), eq(COMPANY), eq(Set.of("PURCHASER")), eq("kupiec@baltyk.pl"));
    }

    @Test
    void connectWithAnInactiveTokenOrUsersUnreachableIsRejected() {
        // the client answers empty for inactive sessions (unknown, revoked, expired/forged JWT) and for failures
        for (String token : List.of("opq_acc_expired", "opq_acc_revoked", "opq_acc_unreachable")) {
            assertThatThrownBy(() -> interceptor.preSend(
                    frame(StompCommand.CONNECT, Map.of("Authorization", "Bearer " + token), null, null), channel))
                    .as(token).isInstanceOf(MessageDeliveryException.class);
        }
        verify(recipients, never()).touch(any(), any(), any(), any());
    }

    @Test
    void lowerCaseHeaderAndNullRolesAreAccepted() {
        when(introspection.introspect("opq_acc_lower")).thenReturn(Optional.of(
                new TokenIntrospectionClient.Introspection(true, USER, COMPANY, null, null, null)));
        Message<?> out = interceptor.preSend(
                frame(StompCommand.CONNECT, Map.of("authorization", "opq_acc_lower"), null, null), channel);
        assertThat(StompHeaderAccessor.wrap(out).getUser()).isInstanceOfSatisfying(StompPrincipal.class,
                p -> assertThat(p.roles()).isEmpty());
    }

    @Test
    void rawJwtOnConnectIsRejected() {
        String raw = TestJwts.bearer(USER, COMPANY, List.of("PURCHASER"), List.of("BUY"));
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.CONNECT, Map.of("Authorization", raw), null, null), channel))
                .isInstanceOf(MessageDeliveryException.class);
    }

    @Test
    void onlyUserDestinationsMayBeSubscribed() {
        StompPrincipal me = new StompPrincipal(USER, COMPANY, Set.of("PURCHASER"), null);
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, Map.of(), "/topic/orders", me), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, Map.of(), "/user/topic/orders", null), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(interceptor.preSend(frame(StompCommand.SUBSCRIBE, Map.of(), "/user/topic/orders", me), channel))
                .isNotNull();
    }
}
