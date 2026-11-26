package com.marianciuc.nexifly.notification.service;

import com.marianciuc.nexifly.commons.context.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Registers the authenticated caller as a recipient (company, roles, e-mail injected by the gateway). */
@Component
public class RecipientTouchInterceptor implements HandlerInterceptor {

    public static final String USER_EMAIL_HEADER = "X-User-Email";
    private static final Logger log = LoggerFactory.getLogger(RecipientTouchInterceptor.class);

    private final RecipientService recipients;

    public RecipientTouchInterceptor(RecipientService recipients) {
        this.recipients = recipients;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        TenantContext.current().ifPresent(user -> {
            try {
                recipients.touch(user.userId(), user.companyId(), user.roles(), request.getHeader(USER_EMAIL_HEADER));
            } catch (RuntimeException e) {
                log.warn("Could not register recipient {}: {}", user.userId(), e.getMessage());
            }
        });
        return true;
    }
}
