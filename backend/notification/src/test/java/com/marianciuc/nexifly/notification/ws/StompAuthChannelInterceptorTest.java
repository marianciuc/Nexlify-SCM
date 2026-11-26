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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.notification.service.RecipientService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

/**
 * IT-WS-01 at unit level: CONNECT needs an opaque token whose session JWT verifies (ADR-005: identity from the JWT
 * claims, never from the session fields); only /user/** may be subscribed (F-08).
 */
class StompAuthChannelInterceptorTest {

    static final String TOKEN = "opq_acc_test123";
    static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @SuppressWarnings("unchecked")
    final ValueOperations<String, String> ops = mock(ValueOperations.class);
    final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    final RecipientService recipients = mock(RecipientService.class);
    final OpaqueTokenResolver resolver = new OpaqueTokenResolver(redis, JsonMapper.builder().build(), TestJwts.decoder());
    final StompAuthChannelInterceptor interceptor = new StompAuthChannelInterceptor(resolver, recipients);
    final MessageChannel channel = mock(MessageChannel.class);

    StompAuthChannelInterceptorTest() {
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenReturn(null);
        session(TOKEN, TestJwts.builder().userId(USER).companyId(COMPANY).roles("PURCHASER", "offline_access")
                .capabilities("BUY").email("kupiec@baltyk.pl").build());
    }

    /** Session as users writes it; the identity fields deliberately differ from the JWT claims. */
    private void session(String token, String jwt) {
        String jwtField = jwt == null ? "" : ",\"keycloakJwt\":\"%s\"".formatted(jwt);
        when(ops.get("opaque:access:" + token)).thenReturn("""
                {"userId":"%s","email":"session@evil.test","companyId":"%s","roles":["PLATFORM_ADMIN"]%s}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), jwtField));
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
    void connectWithExpiredForgedOrWrongIssuerSessionJwtIsRejected() {
        session("opq_acc_expired", TestJwts.builder().userId(USER).companyId(COMPANY).roles("PURCHASER")
                .expired().build());
        session("opq_acc_forged", TestJwts.builder().userId(USER).companyId(COMPANY).roles("PURCHASER")
                .signedWithForeignKey().build());
        session("opq_acc_issuer", TestJwts.builder().userId(USER).issuer("http://evil.test/realms/nexlify").build());
        session("opq_acc_nouser", TestJwts.builder().without("user_id").build());
        session("opq_acc_nojwt", null);
        session("opq_acc_garbage", "not.a.jwt");
        for (String token : List.of("opq_acc_expired", "opq_acc_forged", "opq_acc_issuer", "opq_acc_nouser",
                "opq_acc_nojwt", "opq_acc_garbage")) {
            assertThatThrownBy(() -> interceptor.preSend(
                    frame(StompCommand.CONNECT, Map.of("Authorization", "Bearer " + token), null, null), channel))
                    .as(token).isInstanceOf(MessageDeliveryException.class);
        }
        verify(recipients, never()).touch(any(), any(), any(), any());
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
