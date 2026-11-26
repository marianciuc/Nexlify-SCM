package com.marianciuc.nexifly.notification.ws;

import java.util.Map;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.notification.service.RecipientTouchInterceptor;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Keeps the gateway identity of the HTTP upgrade request, if any. It is present only when platform-commons accepted
 * the {@code X-User-*} headers, i.e. they carried a valid gateway signature ({@code X-Internal-Auth}); in insecure
 * local-dev mode commons trusts them unsigned. Browsers cannot set these headers on a WebSocket handshake, so
 * normally the STOMP CONNECT token is what authenticates.
 */
public class GatewayIdentityHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR = "nexlify.gatewayPrincipal";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        TenantContext.current().ifPresent(user -> attributes.put(ATTR, new StompPrincipal(user.userId(),
                user.companyId(), user.roles(),
                request.getHeaders().getFirst(RecipientTouchInterceptor.USER_EMAIL_HEADER))));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                               Exception exception) {
        // nothing
    }
}
