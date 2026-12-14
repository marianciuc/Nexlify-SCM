package com.marianciuc.nexifly.analytics.web;

import com.marianciuc.nexifly.analytics.config.SecurityConfig;
import com.marianciuc.nexifly.analytics.profit.ProfitAnalyticsService;
import com.marianciuc.nexifly.analytics.service.BuyerAnalyticsService;
import com.marianciuc.nexifly.analytics.service.PlatformAnalyticsService;
import com.marianciuc.nexifly.analytics.service.RiskScoreService;
import com.marianciuc.nexifly.analytics.service.SellerAnalyticsService;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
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

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shape checks against the TS types and role checks (note 03 §5.1, T-AN-05). */
@WebMvcTest(controllers = {AnalyticsController.class, RiskController.class, ProfitController.class})
@Import(SecurityConfig.class)
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class})
class AnalyticsControllerTest {

    static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000010");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    BuyerAnalyticsService buyer;
    @MockitoBean
    SellerAnalyticsService seller;
    @MockitoBean
    PlatformAnalyticsService platform;
    @MockitoBean
    RiskScoreService risk;
    @MockitoBean
    ProfitAnalyticsService profit;

    static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String roles, String caps) {
        return request.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), TENANT.toString(), roles, caps));
    }

    @Test
    void buyerDashboardShape() throws Exception {
        when(buyer.dashboard(eq(TENANT), eq("30"))).thenReturn(new Dto.BuyerDashboardAnalytics("30", false, "70.00", null,
                List.of(new Dto.SavingsByOrder("o1", "ZAM/1", "Agro-Pol", "70.00")), 96.0, 24, 25, 2.4,
                new Dto.FastestSeller("Agro-Pol", 1.8), List.of(), List.of(new Dto.MonthValue("2026-11", 90000))));
        mvc.perform(as(get("/api/v1/analytics/buyer").param("period", "30"), "PURCHASER", "BUY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("30"))
                .andExpect(jsonPath("$.empty").value(false))
                .andExpect(jsonPath("$.savings").value("70.00"))
                .andExpect(jsonPath("$.savingsDeltaPct").isEmpty())
                .andExpect(jsonPath("$.savingsByOrder[0].orderNumber").value("ZAM/1"))
                .andExpect(jsonPath("$.otifPct").value(96.0))
                .andExpect(jsonPath("$.otifOnTime").value(24))
                .andExpect(jsonPath("$.fastestSeller.days").value(1.8))
                .andExpect(jsonPath("$.noDataSellers").isArray())
                .andExpect(jsonPath("$.months[0].month").value("2026-11"));
    }

    @Test
    void sellerCannotReadBuyerDashboardAndAnonymousIsRejected() throws Exception {
        mvc.perform(as(get("/api/v1/analytics/buyer"), "SALES_MANAGER", "SELL"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/analytics/buyer")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/analytics/buyer").header("Authorization", TestJwts.builder()
                        .companyId(TENANT).roles("PURCHASER").signedWithForeignKey().bearer()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/analytics/buyer").header("Authorization", TestJwts.builder()
                        .companyId(TENANT).roles("PURCHASER").expired().bearer()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tenantComesFromTheJwtNotFromHeaders() throws Exception { // ADR-005: a spoofed X-Tenant-Id is ignored
        UUID foreign = UUID.fromString("00000000-0000-0000-0000-000000000099");
        when(buyer.dashboard(eq(TENANT), any())).thenReturn(new Dto.BuyerDashboardAnalytics("30", true, "0.00", null,
                List.of(), null, 0, 0, null, null, List.of(), List.of()));
        mvc.perform(as(get("/api/v1/analytics/buyer").param("period", "30"), "PURCHASER", "BUY")
                        .header("X-Tenant-Id", foreign.toString()))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(buyer).dashboard(eq(TENANT), any());
        org.mockito.Mockito.verify(buyer, org.mockito.Mockito.never()).dashboard(eq(foreign), any());
    }

    @Test
    void warehouseOperatorHasNoProfit() throws Exception {
        mvc.perform(as(get("/api/v1/analytics/seller/profit"), "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").exists());
    }

    @Test
    void scorecardShape() throws Exception {
        when(seller.scorecard(TENANT)).thenReturn(new Dto.SellerScorecard(92.0, 214, 90, List.of(
                new Dto.ScoreComponent("otif", 96, 60, 96, 206, 214, null),
                new Dto.ScoreComponent("disputes", 1.4, 20, 98.6, 3, 214, 1)),
                List.of(new Dto.ProfitTrendPoint("2026-11", 92, 85))));
        mvc.perform(as(get("/api/v1/analytics/seller/scorecard"), "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(92.0))
                .andExpect(jsonPath("$.windowDays").value(90))
                .andExpect(jsonPath("$.components[0].id").value("otif"))
                .andExpect(jsonPath("$.components[0].accepted").doesNotExist())
                .andExpect(jsonPath("$.components[1].accepted").value(1))
                .andExpect(jsonPath("$.history[0].previous").value(85.0));
    }

    @Test
    void platformKpisShapeForAdmin() throws Exception {
        when(platform.kpis(any())).thenReturn(new Dto.PlatformKpis("2026-11", "48210.00", -32.0, null, null, 0.952, 0.8,
                612, null, null, "1840000.00", 14.0, 186, 12, true));
        mvc.perform(as(get("/api/v1/analytics/platform/kpis").param("period", "2026-11"), "PLATFORM_ADMIN", "PLATFORM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period").value("2026-11"))
                .andExpect(jsonPath("$.buyerSavings").value("48210.00"))
                .andExpect(jsonPath("$.fillRate").isEmpty())
                .andExpect(jsonPath("$.gmv").value("1840000.00"))
                .andExpect(jsonPath("$.insufficientData").value(true));
        mvc.perform(as(get("/api/v1/analytics/platform/kpis"), "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }

    @Test
    void riskCompaniesShape() throws Exception {
        when(risk.companyScores()).thenReturn(List.of(new Dto.CompanyRiskScore(TENANT.toString(), "Hurtownia Bałtyk",
                "5833104512", "A", "LOW", null, new Dto.ScoreChange(79, 82), false, "2026-11-26")));
        mvc.perform(as(get("/api/v1/risk/companies"), "FINANCE_OFFICER", "PLATFORM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].buyerTier").value("A"))
                .andExpect(jsonPath("$[0].sellerScore").isEmpty())
                .andExpect(jsonPath("$[0].scoreChange.to").value(82.0))
                .andExpect(jsonPath("$[0].isNew").value(false))
                .andExpect(jsonPath("$[0].updatedAt").value("2026-11-26"));
        mvc.perform(as(get("/api/v1/risk/companies"), "PLATFORM_ADMIN", "PLATFORM"))
                .andExpect(status().isForbidden());
    }

    @Test
    void platformRevenueIsForPlatformFinanceOnly() throws Exception { // note 35 §9, §12
        when(profit.platform(any(), any())).thenReturn(new Dto.PlatformRevenueReport("2026-11-01", "2026-11-30", 1, 1, 1,
                "2648.00", "596.27", "3244.27", "79.44", "596.27", "433.65", "162.62", 27.3, "242.06", 7.46,
                "3244.27", "242.06", 7.46, List.of(new Dto.PlatformRevenueMonth("2026-11", 79.44, 162.62, 0))));
        mvc.perform(as(get("/api/v1/analytics/profit/platform"), "PLATFORM_ADMIN", "PLATFORM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revenue").value("242.06"))
                .andExpect(jsonPath("$.takeRatePct").value(7.46))
                .andExpect(jsonPath("$.months[0].logisticsMargin").value(162.62));
        mvc.perform(as(get("/api/v1/analytics/profit/platform"), "COMPANY_ADMIN", "SELL"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sellerProfitBreakdownIsTenantScoped() throws Exception {
        when(profit.sellerBreakdown(eq(TENANT), any(), any(), eq("buyer"))).thenReturn(new Dto.SellerProfitBreakdown(
                "2026-11-01", "2026-11-30", "buyer", 1, 2, 2, "2648.00", "2124.68", "0.00", "79.44", "443.88", 19.8, 16.8,
                0.0, 0.0, List.of(new Dto.ProfitGroupRow("b1", "Pomorze Bud", 1, 160, "2648.00", "2124.68", "79.44",
                "443.88", 19.8, 16.8))));
        mvc.perform(as(get("/api/v1/analytics/profit/seller").param("groupBy", "buyer"), "SALES_MANAGER", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profit").value("443.88"))
                .andExpect(jsonPath("$.rows[0].label").value("Pomorze Bud"));
        mvc.perform(as(get("/api/v1/analytics/profit/seller"), "WAREHOUSE_OPERATOR", "SELL"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/api/v1/analytics/profit/orders/" + UUID.randomUUID()), "PURCHASER", "BUY"))
                .andExpect(status().isForbidden());
    }
}
