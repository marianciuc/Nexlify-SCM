package com.marianciuc.nexifly.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Every authenticated REST call registers the caller as a recipient; failures never block the request. */
class RecipientTouchInterceptorTest {

    final RecipientService recipients = mock(RecipientService.class);
    final RecipientTouchInterceptor interceptor = new RecipientTouchInterceptor(recipients);
    final CurrentUser user = new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), Set.of("PURCHASER"), Set.of("BUY"),
            "jan@example.pl");

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anonymousRequestTouchesNothing() {
        assertThat(handle()).isTrue();
        verifyNoInteractions(recipients);
    }

    @Test
    void authenticatedCallerIsRegistered() {
        authenticate();
        assertThat(handle()).isTrue();
        verify(recipients).touch(user.userId(), user.companyId(), user.roles(), "jan@example.pl");
    }

    @Test
    void projectionFailureDoesNotBlockTheRequest() {
        authenticate();
        doThrow(new IllegalStateException("db down")).when(recipients).touch(any(), any(), any(), any());
        assertThat(handle()).isTrue();
    }

    private void authenticate() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    private boolean handle() {
        return interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), new Object());
    }
}
