package com.marianciuc.nexifly.integration.fx;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.marianciuc.nexifly.commons.autoconfigure.NexlifyJwtAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifySecurityAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyTimeAutoConfiguration;
import com.marianciuc.nexifly.commons.autoconfigure.NexlifyWebAutoConfiguration;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.test.TestJwtDecoderAutoConfiguration;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.integration.config.SecurityConfig;
import com.marianciuc.nexifly.integration.fx.web.FxRateController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = FxRateController.class)
@Import(SecurityConfig.class)
@ImportAutoConfiguration({NexlifyWebAutoConfiguration.class, TestJwtDecoderAutoConfiguration.class,
        NexlifyJwtAutoConfiguration.class, NexlifySecurityAutoConfiguration.class, NexlifyTimeAutoConfiguration.class})
class FxRateControllerWebTest {

    private static final String TENANT = "00000000-0000-0000-0000-000000000020";
    private static final FxRate EUR = new FxRate("EUR", LocalDate.of(2026, 12, 11), new BigDecimal("4.4788"),
            "241/A/NBP/2026");

    @Autowired
    MockMvc mvc;
    @MockitoBean
    FxRateService service;

    private static MockHttpServletRequestBuilder user(MockHttpServletRequestBuilder b) {
        return b.header("Authorization", TestJwts.bearer(UUID.randomUUID().toString(), TENANT, "BUYER", "BUY"));
    }

    @Test
    void rateOnADayReturnsThePublishedOne() throws Exception {
        when(service.asOf("EUR", LocalDate.of(2026, 12, 13))).thenReturn(EUR);
        when(service.mode()).thenReturn("LIVE");

        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR").param("date", "2026-12-13")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.requestedDate").value("2026-12-13"))
                .andExpect(jsonPath("$.rateDate").value("2026-12-11"))
                .andExpect(jsonPath("$.mid").value(4.4788))
                .andExpect(jsonPath("$.table").value("241/A/NBP/2026"))
                .andExpect(jsonPath("$.source").value("LIVE"));
    }

    @Test
    void rateWithoutADateIsToday() throws Exception {
        when(service.asOf(eq("EUR"), any())).thenReturn(EUR);

        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR"))).andExpect(status().isOk());
    }

    @Test
    void vatConversionConvertsForTheTaxPoint() throws Exception {
        var conv = new FxRateService.VatConversion(EUR, LocalDate.of(2026, 12, 14), new BigDecimal("100.00"),
                new BigDecimal("23.00"), new BigDecimal("123.00"), new BigDecimal("447.88"), new BigDecimal("103.01"),
                new BigDecimal("550.89"));
        when(service.convertForVat("EUR", LocalDate.of(2026, 12, 14), new BigDecimal("100"), new BigDecimal("23")))
                .thenReturn(conv);
        when(service.mode()).thenReturn("MOCK");

        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR/vat-conversion").param("taxPoint", "2026-12-14")
                        .param("net", "100").param("vat", "23")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rateDate").value("2026-12-11"))
                .andExpect(jsonPath("$.netPln").value(447.88))
                .andExpect(jsonPath("$.vatPln").value(103.01))
                .andExpect(jsonPath("$.grossPln").value(550.89))
                .andExpect(jsonPath("$.source").value("MOCK"));
    }

    @Test
    void malformedInputIs400() throws Exception {
        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR").param("date", "13.12.2026")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR/vat-conversion").param("taxPoint", "2026-12-14")
                        .param("net", "abc")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void amountsAreStrictlyValidatedBeforeParsing() throws Exception {
        for (String bad : new String[] {"1e999999999", "1E5", "1234567890123456", "1.1234567", "-5", "+5", " 5", "5.", ".5"}) {
            mvc.perform(user(get("/api/v1/integration/fx-rates/EUR/vat-conversion").param("taxPoint", "2026-12-14")
                            .param("net", bad)))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(user(get("/api/v1/integration/fx-rates/EUR/vat-conversion").param("taxPoint", "2026-12-14")
                            .param("net", "1").param("vat", bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void domainErrorsKeepTheirStatus() throws Exception {
        when(service.asOf(eq("XXX"), any())).thenThrow(new ValidationException("FX_CURRENCY_UNSUPPORTED", "no"));
        when(service.asOf(eq("EUR"), eq(LocalDate.of(2026, 1, 1)))).thenThrow(new NotFoundException("FX_RATE_NOT_FOUND", "none"));

        mvc.perform(user(get("/api/v1/integration/fx-rates/XXX"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("FX_CURRENCY_UNSUPPORTED"));
        mvc.perform(user(get("/api/v1/integration/fx-rates/EUR").param("date", "2026-01-01")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FX_RATE_NOT_FOUND"));
    }

    @Test
    void anonymousCallsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/integration/fx-rates/EUR")).andExpect(status().isUnauthorized());
    }
}
