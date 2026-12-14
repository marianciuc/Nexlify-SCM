package com.marianciuc.nexifly.notification.ws;

import java.security.Principal;
import java.util.Map;

import com.marianciuc.nexifly.notification.service.RecipientService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * STOMP security (note 12 §3, §8, F-08): CONNECT needs a valid opaque token (resolved to the session JWT and verified, or a JWT-verified handshake identity),
 * otherwise the frame is rejected and the client receives STOMP ERROR; SUBSCRIBE only to {@code /user/**}
 * (per-user destinations — no broadcast topics); SEND to the application is not offered.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);

    private final OpaqueTokenResolver tokens;
    private final RecipientService recipients;

    public StompAuthChannelInterceptor(OpaqueTokenResolver tokens, RecipientService recipients) {
        this.tokens = tokens;
        this.recipients = recipients;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        switch (command) {
            case CONNECT, STOMP -> connect(accessor);
            case SUBSCRIBE -> subscribe(accessor);
            case SEND -> throw new AccessDeniedException("SEND is not supported");
            default -> {
                // DISCONNECT, UNSUBSCRIBE, ACK, NACK: fine
            }
        }
        return message;
    }

    private void connect(StompHeaderAccessor accessor) {
        StompPrincipal principal = tokens.resolve(accessor.getFirstNativeHeader("Authorization"))
                .or(() -> tokens.resolve(accessor.getFirstNativeHeader("authorization")))
                .orElseGet(() -> handshakePrincipal(accessor));
        if (principal == null) {
            log.debug("Rejected STOMP CONNECT without a valid token");
            throw new MessageDeliveryException("Unauthorized: valid Bearer token required on CONNECT");
        }
        accessor.setUser(principal);
        try {
            recipients.touch(principal.userId(), principal.companyId(), principal.roles(), principal.email());
            String language = accessor.getFirstNativeHeader("Accept-Language");
            if (language != null) {
                recipients.updateLocale(principal.userId(), language); // UI language of the SPA (pl/en/ru)
            }
        } catch (RuntimeException e) {
            log.warn("Could not register recipient {}: {}", principal.userId(), e.getMessage());
        }
    }

    private void subscribe(StompHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (!(user instanceof StompPrincipal)) {
            throw new AccessDeniedException("Not authenticated");
        }
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith("/user/")) {
            throw new AccessDeniedException("Only /user/** destinations may be subscribed");
        }
    }

    private static StompPrincipal handshakePrincipal(StompHeaderAccessor accessor) {
        Map<String, Object> attrs = accessor.getSessionAttributes();
        Object p = attrs == null ? null : attrs.get(GatewayIdentityHandshakeInterceptor.ATTR);
        return p instanceof StompPrincipal sp ? sp : null;
    }
}
