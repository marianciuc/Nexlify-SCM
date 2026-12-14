package com.marianciuc.nexifly.notification.ws;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.notification.service.RecipientService;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

/** The SPA sends its UI language on STOMP CONNECT; it selects the language of notifications and e-mails. */
class StompLocaleTest {

    static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    final OpaqueTokenResolver tokens = mock(OpaqueTokenResolver.class);
    final RecipientService recipients = mock(RecipientService.class);
    final StompAuthChannelInterceptor interceptor = new StompAuthChannelInterceptor(tokens, recipients);

    StompLocaleTest() {
        when(tokens.resolve(anyString())).thenReturn(Optional.of(new StompPrincipal(USER, UUID.randomUUID(),
                Set.of("PURCHASER"), "a@b.pl")));
    }

    private Message<byte[]> connect(Map<String, String> headers) {
        StompHeaderAccessor a = StompHeaderAccessor.create(StompCommand.CONNECT);
        headers.forEach(a::addNativeHeader);
        a.setSessionAttributes(new HashMap<>());
        a.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], a.getMessageHeaders());
    }

    @Test
    void acceptLanguageOnConnectUpdatesTheRecipientLocale() {
        interceptor.preSend(connect(Map.of("Authorization", "Bearer t", "Accept-Language", "ru")),
                mock(MessageChannel.class));
        verify(recipients).updateLocale(USER, "ru");
    }

    @Test
    void withoutTheHeaderTheLocaleIsLeftAlone() {
        interceptor.preSend(connect(Map.of("Authorization", "Bearer t")), mock(MessageChannel.class));
        verify(recipients, never()).updateLocale(any(), any());
    }
}
