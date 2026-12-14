package com.marianciuc.nexifly.inventory.config;

import java.io.IOException;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * System clients (integration imports) call with the system identity and name the company they act for in
 * {@code X-Acting-Company-Id} (note 03 §5). The header is honoured ONLY for an authenticated caller with role
 * {@code SYSTEM_INTERNAL}, proven by a verified Keycloak JWT (ADR-005: the {@code nexlify-internal} service account);
 * it becomes the tenant of the request. For any other caller (and any unauthenticated one) the header is ignored;
 * the gateway strips it from client requests anyway.
 */
public class ActingCompanyFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Acting-Company-Id";
    public static final String SYSTEM_ROLE = "SYSTEM_INTERNAL";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String acting = request.getHeader(HEADER);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (acting != null && !acting.isBlank() && auth != null && auth.getPrincipal() instanceof CurrentUser user
                && user.hasRole(SYSTEM_ROLE)) {
            UUID company;
            try {
                company = UUID.fromString(acting.trim());
            } catch (IllegalArgumentException e) {
                response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid " + HEADER);
                return;
            }
            CurrentUser actingUser = new CurrentUser(user.userId(), company, user.roles(), user.capabilities(),
                    user.email());
            // keep the verified system JWT so downstream calls inside this request still carry it
            var jwt = auth instanceof GatewayAuthenticationToken token ? token.jwt().orElse(null) : null;
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new GatewayAuthenticationToken(actingUser, auth.getAuthorities(), jwt));
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
