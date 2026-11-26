package com.marianciuc.nexifly.commons.security;

import java.io.IOException;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/** Puts {@code userId} / {@code companyId} of the authenticated caller into the MDC for the rest of the chain. */
public class CurrentUserMdcFilter extends OncePerRequestFilter {

    static final String MDC_USER_ID = "userId";
    static final String MDC_COMPANY_ID = "companyId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CurrentUser user = TenantContext.current().orElse(null);
        if (user == null) {
            chain.doFilter(request, response);
            return;
        }
        MDC.put(MDC_USER_ID, user.userId().toString());
        if (user.companyId() != null) {
            MDC.put(MDC_COMPANY_ID, user.companyId().toString());
        }
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_USER_ID);
            MDC.remove(MDC_COMPANY_ID);
        }
    }
}
