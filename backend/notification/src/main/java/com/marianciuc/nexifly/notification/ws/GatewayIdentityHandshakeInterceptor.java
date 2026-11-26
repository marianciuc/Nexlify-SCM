package com.marianciuc.nexifly.notification.ws;

import java.util.Map;

import com.marianciuc.nexifly.commons.context.TenantContext;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Keeps the identity of the HTTP upgrade request, if any: present only when the upgrade carried a bearer JWT that the
 * commons resource server verified (claims only, ADR-005). Browsers cannot set headers on a WebSocket handshake, so
 * normally the STOMP CONNECT opaque token is what authenticates ({@link OpaqueTokenResolver}).
 */
public class GatewayIdentityHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR = "nexlify.gatewayPrincipal";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        TenantContext.current().ifPresent(user -> attributes.put(ATTR, new StompPrincipal(user.userId(),
                user.companyId(), user.roles(), user.email())));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
                               Exception exception) {
        // nothing
    }
}
