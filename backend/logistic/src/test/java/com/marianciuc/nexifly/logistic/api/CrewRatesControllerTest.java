package com.marianciuc.nexifly.logistic.api;

import java.math.BigDecimal;
import java.time.Instant;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyIdempotencyAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.idempotency.IdempotencyStore;
import com.marianciuc.nexifly.commons.idempotency.InMemoryIdempotencyStore;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
import com.marianciuc.nexifly.logistic.carrier.DriverAccounts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.config.SecurityConfig;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SCR-418 crew rates: read / update, Bean Validation as ProblemDetail, RBAC, Idempotency-Key replay (commons). */
@WebMvcTest(controllers = CrewRatesController.class)
@EnableConfigurationProperties(LogisticsProperties.class)
@Import({SecurityConfig.class, CarrierScopeResolver.class, LogisticsProblemAdvice.class, Json.class, CrewRatesControllerTest.Store.class})
@ImportAutoConfiguration({TestJwtDecoderAutoConfiguration.class, NexlifyJwtAutoConfiguration.class,
        NexlifySecurityAutoConfiguration.class, NexlifyWebAutoConfiguration.class,
        NexlifyIdempotencyAutoConfiguration.class})
class CrewRatesControllerTest {

    static final String URL = "/api/v1/logistics/planning/settings/crew-rates";
    static final String USER = "11111111-1111-1111-1111-111111111111";
    static final String CARRIER = "00000000-0000-0000-0000-000000000001";
    static final String BUYER = "00000000-0000-0000-0000-000000000010";
    static final String VALID = """
            {"overnightAllowance": 210.50, "secondDriverPerHour": 52, "overtimeFactor": 1.75}""";

    @TestConfiguration
    static class Store {
        @Bean
        IdempotencyStore idempotencyStore() {
            return new InMemoryIdempotencyStore();
        }
    }

    @Autowired
    MockMvc mvc;
    @MockitoBean
    LogisticEntitlements entitlements;
    @MockitoBean
    DriverAccounts driverAccounts;
    @MockitoBean
    CrewRatesService crewRates;

    String planner;

    @BeforeEach
    void setUp() {
        planner = TestJwts.bearer(USER, CARRIER, "LOGISTICS_PLANNER", "CARRY");
        when(crewRates.view(any())).thenReturn(new CrewRatesService.View(TestTypes.crewRates(), null));
        when(crewRates.update(any(), any(), any(), any())).thenReturn(new CrewRatesService.View(
                new CrewPlanner.Rates(new BigDecimal("210.50"), new BigDecimal("52.00"), new BigDecimal("1.750")),
                Instant.parse("2026-11-27T10:00:00Z")));
    }

    @Test
    @DisplayName("GET: defaults from configuration, updatedAt null")
    void readsDefaults() throws Exception {
        mvc.perform(get(URL).header("Authorization", planner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overnightAllowance").value(180.0))
                .andExpect(jsonPath("$.secondDriverPerHour").value(45.0))
                .andExpect(jsonPath("$.overtimeFactor").value(1.5))
                .andExpect(jsonPath("$.updatedAt").isEmpty());
    }

    @Test
    @DisplayName("PUT: stores the rates and returns them with updatedAt")
    void updates() throws Exception {
        mvc.perform(put(URL).header("Authorization", planner).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overnightAllowance").value(210.5))
                .andExpect(jsonPath("$.overtimeFactor").value(1.75))
                .andExpect(jsonPath("$.updatedAt").value("2026-11-27T10:00:00Z"));
        verify(crewRates).update(any(), eq(new BigDecimal("210.50")), eq(new BigDecimal("52")), eq(new BigDecimal("1.75")));
    }

    @Test
    @DisplayName("PUT: negative / missing / factor < 1 → 400 VALIDATION_FAILED ProblemDetail, nothing stored")
    void rejectsInvalid() throws Exception {
        for (String body : new String[]{
                "{\"overnightAllowance\": -1, \"secondDriverPerHour\": 45, \"overtimeFactor\": 1.5}",
                "{\"overnightAllowance\": 180, \"secondDriverPerHour\": -0.01, \"overtimeFactor\": 1.5}",
                "{\"overnightAllowance\": 180, \"secondDriverPerHour\": 45, \"overtimeFactor\": 0.9}",
                "{\"overnightAllowance\": 180, \"secondDriverPerHour\": 45}"}) {
            mvc.perform(put(URL).header("Authorization", planner).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(header().string("Content-Type", "application/problem+json"))
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").exists());
        }
        verify(crewRates, never()).update(any(), any(), any(), any());
    }

    @Test
    @DisplayName("service-level rejection → 422 ProblemDetail")
    void serviceRejection() throws Exception {
        DomainException ex = LogisticsErrors.unprocessable("CREW_RATES_INVALID", "Overtime factor must be at least 1");
        when(crewRates.update(any(), any(), any(), any())).thenThrow(ex);
        mvc.perform(put(URL).header("Authorization", planner).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CREW_RATES_INVALID"));
    }

    @Test
    @DisplayName("RBAC: no token 401, buyer 403 (read and write), logistics roles pass")
    void authorization() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isUnauthorized());
        String purchaser = TestJwts.bearer(USER, BUYER, "PURCHASER", "BUY");
        mvc.perform(get(URL).header("Authorization", purchaser)).andExpect(status().isForbidden());
        mvc.perform(put(URL).header("Authorization", purchaser).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isForbidden());
        String driver = TestJwts.bearer(USER, CARRIER, "DRIVER", "CARRY");
        mvc.perform(put(URL).header("Authorization", driver).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isForbidden());
        verify(crewRates, never()).update(any(), any(), any(), any());
        mvc.perform(put(URL).header("Authorization", TestJwts.bearer(USER, CARRIER, "PLATFORM_ADMIN", "CARRY"))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Idempotency-Key: a repeated PUT is replayed, the update runs once")
    void idempotentReplay() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(put(URL).header("Authorization", planner).header("Idempotency-Key", "crew-1")
                            .contentType(MediaType.APPLICATION_JSON).content(VALID))
                    .andExpect(status().isOk());
        }
        verify(crewRates, times(1)).update(any(), any(), any(), any());
    }
}
