package com.marianciuc.nexifly.notification.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.notification.config.SecurityConfig;
import com.marianciuc.nexifly.notification.service.NotificationQueryService;
import com.marianciuc.nexifly.notification.service.PreferencesService;
import com.marianciuc.nexifly.notification.service.RecipientService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Shape checks against frontend {@code AppNotification} / {@code NotificationPreferences}; own data only. */
@WebMvcTest(NotificationController.class)
@Import(SecurityConfig.class)
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class NotificationControllerTest {

    static final String USER = "11111111-1111-1111-1111-111111111111";
    static final String COMPANY = "00000000-0000-0000-0000-000000000020";
    static final String AUTH = TestJwts.bearer(USER, COMPANY, "SALES_MANAGER", "SELL");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    NotificationQueryService notifications;
    @MockitoBean
    PreferencesService preferences;
    @MockitoBean
    RecipientService recipients;

    @Test
    void listReturnsAppNotificationsOfTheCaller() throws Exception {
        AppNotificationDto n = new AppNotificationDto(UUID.randomUUID().toString(), "Nowe zamówienie ZAM/1", "Treść",
                "ORDER", "2026-11-26T10:00:00Z", false, "ZAM/1", "Sprzedaż", "/supplier/orders");
        when(notifications.list(eq(UUID.fromString(USER)), eq(false), anyInt(), anyInt()))
                .thenReturn(PageResponse.of(List.of(n), 0, 50, 1));
        mvc.perform(get("/api/v1/notifications").header("Authorization",
                        TestJwts.builder().userId(USER).companyId(COMPANY).roles("SALES_MANAGER")
                                .capabilities("SELL").email("s@agro.pl").bearer())
                        .header("X-User-Email", "spoofed@evil.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(n.id()))
                .andExpect(jsonPath("$.content[0].title").value("Nowe zamówienie ZAM/1"))
                .andExpect(jsonPath("$.content[0].message").value("Treść"))
                .andExpect(jsonPath("$.content[0].type").value("ORDER"))
                .andExpect(jsonPath("$.content[0].timestamp").value("2026-11-26T10:00:00Z"))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andExpect(jsonPath("$.content[0].referenceId").value("ZAM/1"))
                .andExpect(jsonPath("$.content[0].source").value("Sprzedaż"))
                .andExpect(jsonPath("$.content[0].href").value("/supplier/orders"));
        verify(recipients).touch(eq(UUID.fromString(USER)), any(), any(), eq("s@agro.pl"));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
    }

    @Test
    void forgedExpiredOrWrongIssuerTokenIsUnauthorized() throws Exception {
        for (String token : List.of(
                TestJwts.builder().userId(USER).companyId(COMPANY).roles("SALES_MANAGER").signedWithForeignKey().bearer(),
                TestJwts.builder().userId(USER).companyId(COMPANY).roles("SALES_MANAGER").expired().bearer(),
                TestJwts.builder().userId(USER).issuer("http://evil.test/realms/nexlify").bearer(),
                TestJwts.builder().without("user_id").bearer(),
                "Bearer opq_acc_not-a-jwt")) {
            mvc.perform(get("/api/v1/notifications").header("Authorization", token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void legacyIdentityHeadersAloneAreIgnored() throws Exception {
        mvc.perform(get("/api/v1/notifications").header("X-User-Id", USER).header("X-Tenant-Id", COMPANY)
                        .header("X-User-Roles", "SALES_MANAGER"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void markReadIsPostAndForeignIdIs404WithCode() throws Exception {
        mvc.perform(post("/api/v1/notifications/{id}/read", UUID.randomUUID()).header("Authorization", AUTH))
                .andExpect(status().isNoContent());
        doThrow(new NotFoundException(NotificationQueryService.NOT_FOUND, "Notification not found"))
                .when(notifications).markRead(any(), anyString());
        mvc.perform(post("/api/v1/notifications/{id}/read", UUID.randomUUID()).header("Authorization", AUTH))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
        mvc.perform(post("/api/v1/notifications/read-all").header("Authorization", AUTH))
                .andExpect(status().isNoContent());
    }

    @Test
    void preferencesHaveTheFrontendShape() throws Exception {
        when(preferences.get(any())).thenReturn(NotificationPreferences.defaults());
        mvc.perform(get("/api/v1/notifications/preferences").header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories.orders.inApp.enabled").value(true))
                .andExpect(jsonPath("$.categories.orders.inApp.locked").doesNotExist())
                .andExpect(jsonPath("$.categories.invoices.email.locked").value(true))
                .andExpect(jsonPath("$.sound").value(true))
                .andExpect(jsonPath("$.dailyDigest").value(false));

        when(preferences.save(any(), any())).thenAnswer(inv -> ((NotificationPreferences) inv.getArgument(1)).normalized());
        mvc.perform(put("/api/v1/notifications/preferences").header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"categories":{"risk":{"inApp":{"enabled":true},"email":{"enabled":false}}},
                                 "sound":false,"dailyDigest":true}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories.risk.email.enabled").value(true))
                .andExpect(jsonPath("$.categories.risk.email.locked").value(true))
                .andExpect(jsonPath("$.sound").value(false));
    }
}
