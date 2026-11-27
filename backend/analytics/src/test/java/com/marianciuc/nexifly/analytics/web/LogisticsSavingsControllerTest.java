package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.config.SecurityConfig;
import com.marianciuc.nexifly.analytics.logistics.LogisticsSavingsService;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/v1/analytics/logistics/savings: shape and roles (note 13 §5, T-AN-05). */
@WebMvcTest(controllers = LogisticsSavingsController.class)
@Import(SecurityConfig.class)
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class LogisticsSavingsControllerTest {

    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";

    @Autowired
    MockMvc mvc;
    @MockitoBean
    LogisticsSavingsService savings;

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String roles) {
        return request.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), PLATFORM, roles, "PLATFORM,CARRY"));
    }

    static LogisticsSavingsService.SavingsReport report() {
        LocalDate d = LocalDate.parse("2026-11-20");
        var run = new LogisticsSavingsService.RunSavings("1201", d, "GRAPHHOPPER", List.of("WAW1"), 8, 3, 0,
                new BigDecimal("1000.00"), new BigDecimal("700.00"), new BigDecimal("300.00"), 0.3,
                new BigDecimal("800"), new BigDecimal("600"), new BigDecimal("720"), new BigDecimal("540"));
        return new LogisticsSavingsService.SavingsReport(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"),
                null, false, 2, LogisticsSavingsService.totals(List.of(run)),
                List.of(new LogisticsSavingsService.SeriesPoint(d, 1, run.soloCost(), run.planCost(), run.savings(), 0.3,
                        new BigDecimal("200"), new BigDecimal("180"))), List.of(run));
    }

    @Test
    void plannerGetsTheSavingsReport() throws Exception {
        when(savings.savings(eq("2026-11-01"), eq("2026-11-30"), isNull())).thenReturn(report());
        mvc.perform(as(get("/api/v1/analytics/logistics/savings").param("from", "2026-11-01").param("to", "2026-11-30"),
                        "LOGISTICS_PLANNER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-11-01"))
                .andExpect(jsonPath("$.excludedFallbackRuns").value(2))
                .andExpect(jsonPath("$.totals.savings").value(300.00))
                .andExpect(jsonPath("$.totals.savingsPct").value(0.3))
                .andExpect(jsonPath("$.totals.kmSaved").value(200))
                .andExpect(jsonPath("$.series[0].date").value("2026-11-20"))
                .andExpect(jsonPath("$.runs[0].planningRunId").value("1201"))
                .andExpect(jsonPath("$.runs[0].depots[0]").value("WAW1"));
    }

    @Test
    void moderatorAndOperatorAreAllowedCompanyRolesAreNot() throws Exception {
        when(savings.savings(any(), any(), any())).thenReturn(report());
        mvc.perform(as(get("/api/v1/analytics/logistics/savings"), "PLATFORM_MODERATOR")).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/analytics/logistics/savings"), "LOGISTICS_OPERATOR")).andExpect(status().isOk());
        mvc.perform(as(get("/api/v1/analytics/logistics/savings"), "COMPANY_ADMIN")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/analytics/logistics/savings"), "DRIVER")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/analytics/logistics/savings")).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidRangeIsAProblem() throws Exception {
        when(savings.savings(eq("x"), any(), any()))
                .thenThrow(new ValidationException("ANALYTICS_INVALID_RANGE", "from/to must be ISO dates (YYYY-MM-DD)"));
        mvc.perform(as(get("/api/v1/analytics/logistics/savings").param("from", "x"), "PLATFORM_ADMIN"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("ANALYTICS_INVALID_RANGE"));
    }
}
