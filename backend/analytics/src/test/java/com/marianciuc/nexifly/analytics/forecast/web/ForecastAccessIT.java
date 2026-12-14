package com.marianciuc.nexifly.analytics.forecast.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.marianciuc.nexifly.analytics.forecast.service.ForecastRunService;
import com.marianciuc.nexifly.analytics.forecast.service.ForecastServiceItBase;
import com.marianciuc.nexifly.commons.test.TestJwts;

/**
 * The forecast API end to end through MockMvc and JWTs: the FORECAST plan gate on every path (spec §5.16, plan Review
 * Focus 4), the roles (read OWN/WSV/SAL/CFN/BUY, manage OWN/WSV/BUY), strict isolation of two companies and the
 * company the inventory snapshot is requested for.
 */
@AutoConfigureMockMvc
class ForecastAccessIT extends ForecastServiceItBase {

    static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000c0c3");
    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final String BASE = "/api/v1/analytics";
    static final String SETTINGS_BODY = """
            {"serviceLevel":"0.950","reviewWeeks":2,"overstockWeeks":12,"deadStockDays":90,"defaultLeadTimeDays":14,
             "version":0}""";
    static final String PRODUCT_BODY = """
            {"leadTimeDays":21,"excluded":false,"note":null,"version":0}""";

    @Autowired
    MockMvc mvc;
    @Autowired
    ForecastRunService runs;

    /** One of the nine endpoints; {@code {P}} in the path stands for a product id. */
    record Endpoint(HttpMethod method, String path, String body) {
        boolean manage() {
            return method != HttpMethod.GET;
        }

        MockHttpServletRequestBuilder build(UUID company, String roles, UUID product) {
            MockHttpServletRequestBuilder b = MockMvcRequestBuilders.request(method,
                    BASE + path.replace("{P}", product.toString()));
            b.header("Authorization", TestJwts.bearer(USER.toString(), company.toString(), roles, "SELL"))
                    .accept(MediaType.APPLICATION_JSON, MediaType.valueOf("text/csv"));
            if (body != null) {
                b.contentType(MediaType.APPLICATION_JSON).content(body);
            }
            return b;
        }
    }

    static final List<Endpoint> NINE = List.of(
            new Endpoint(HttpMethod.GET, "/replenishment", null),
            new Endpoint(HttpMethod.GET, "/replenishment.csv", null),
            new Endpoint(HttpMethod.GET, "/replenishment/{P}", null),
            new Endpoint(HttpMethod.GET, "/forecast/runs", null),
            new Endpoint(HttpMethod.GET, "/forecast/settings", null),
            new Endpoint(HttpMethod.GET, "/forecast/audit", null),
            new Endpoint(HttpMethod.POST, "/forecast/runs", null),
            new Endpoint(HttpMethod.PUT, "/forecast/settings", SETTINGS_BODY),
            new Endpoint(HttpMethod.PUT, "/forecast/products/{P}/settings", PRODUCT_BODY));

    @BeforeEach
    void stubSnapshots() {
        when(snapshots.snapshot(A)).thenReturn(snap(stock(P1, "P-1", 5)));
        when(snapshots.snapshot(B)).thenReturn(snap(stock(P2, "P-2", 7)));
    }

    /** Company on Magazyn Pro with a stored run and result for {@code product}. */
    void proCompanyWithResults(UUID company, UUID product) {
        forecastPlan(company);
        weeklySales(company, product, 30, 10);
        runs.runNightly(company);
        clearInvocations(snapshots);
    }

    ResultActions call(Endpoint e, UUID company, String roles, UUID product) throws Exception {
        return mvc.perform(e.build(company, roles, product));
    }

    @Test
    void everyProEndpointIs402WithoutForecast() throws Exception {
        startPlan(C);
        UUID noRow = UUID.fromString("00000000-0000-0000-0000-00000000c0d4");
        assertThat(NINE).hasSize(9);
        for (UUID company : List.of(C, noRow)) {
            for (Endpoint e : NINE) {
                call(e, company, "COMPANY_ADMIN", P1)
                        .andExpect(status().isPaymentRequired())
                        .andExpect(jsonPath("$.code").value("FEATURE_NOT_IN_PLAN"))
                        .andExpect(jsonPath("$.feature").value("FORECAST"));
            }
        }
        // the gate is first: nothing was run, saved or fetched
        assertThat(count("SELECT count(*) FROM forecast_runs")).isZero();
        assertThat(count("SELECT count(*) FROM forecast_settings")).isZero();
        assertThat(count("SELECT count(*) FROM forecast_audit")).isZero();
        verify(snapshots, never()).snapshot(any());
    }

    @Test
    void proCompanyGets200() throws Exception {
        proCompanyWithResults(A, P1);

        call(NINE.get(0), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.run.trigger").value("NIGHTLY"))
                .andExpect(jsonPath("$.settings.version").value(0))
                .andExpect(jsonPath("$.counts.ORDER_NOW").value(1))
                .andExpect(jsonPath("$.counts.EXCLUDED").value(0))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(P1.toString()))
                .andExpect(jsonPath("$.items[0].status").value("ORDER_NOW"))
                .andExpect(jsonPath("$.items[0].wape").isNumber())
                .andExpect(jsonPath("$.items[0].wapeReason").doesNotExist())
                .andExpect(jsonPath("$.items[0].available").value(5));
        call(NINE.get(1), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"dozamawianie_2026-12-08.csv\""))
                .andExpect(result -> {
                    byte[] body = result.getResponse().getContentAsByteArray();
                    assertThat(body).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
                    assertThat(new String(body, java.nio.charset.StandardCharsets.UTF_8)).contains("P-1")
                            .contains("Status;");
                    assertThat(result.getResponse().getHeader("X-Export-Truncated")).isNull();
                });
        call(NINE.get(2), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.item.productId").value(P1.toString()))
                .andExpect(jsonPath("$.history.length()").value(156))
                .andExpect(jsonPath("$.forecast.length()").value(12))
                .andExpect(jsonPath("$.calculation.z").value(1.6449))
                .andExpect(jsonPath("$.productSettings.version").value(0));
        call(NINE.get(3), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("OK"));
        call(NINE.get(4), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceLevel").value("0.950"))
                .andExpect(jsonPath("$.version").value(0));
        call(NINE.get(5), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        call(NINE.get(6), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.trigger").value("MANUAL"))
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.requestedByEmail").isString());
        // the manual run just happened: the settings save succeeds and defers its run
        call(NINE.get(7), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.version").value(1))
                .andExpect(jsonPath("$.runDeferred").value(true))
                .andExpect(jsonPath("$.nextAllowedAt").isString());
        CLOCK.set(NOW.plusSeconds(60));   // the PRODUCT run must be newer than the nightly one to be the latest result
        call(NINE.get(8), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.leadTimeDays").value(21))
                .andExpect(jsonPath("$.item.productId").value(P1.toString()))
                .andExpect(jsonPath("$.item.leadTimeSource").value("OVERRIDE"))
                .andExpect(jsonPath("$.item.leadTimeDays").value(21.0));
        call(NINE.get(5), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void secondManualRunWithinTenMinutesIs409() throws Exception {
        proCompanyWithResults(A, P1);
        call(NINE.get(6), A, "COMPANY_ADMIN", P1).andExpect(status().isOk());
        call(NINE.get(6), A, "COMPANY_ADMIN", P1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FORECAST_RUN_TOO_SOON"))
                .andExpect(jsonPath("$.nextAllowedAt").isString());
    }

    @Test
    void invalidSettingsAre422AndQueryErrorsAre400() throws Exception {
        proCompanyWithResults(A, P1);
        mvc.perform(NINE.get(7).build(A, "COMPANY_ADMIN", P1).content(SETTINGS_BODY.replace("0.950", "0.5")))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("FORECAST_SETTINGS_INVALID"));
        mvc.perform(NINE.get(0).build(A, "COMPANY_ADMIN", P1).param("sort", "price"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(NINE.get(0).build(A, "COMPANY_ADMIN", P1).param("status", "NOPE"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(NINE.get(0).build(A, "COMPANY_ADMIN", P1).param("supplierId", "not-a-uuid"))
                .andExpect(status().isBadRequest());
        mvc.perform(NINE.get(0).build(A, "COMPANY_ADMIN", P1).param("q", "p-1").param("sort", "name")
                        .param("status", "ORDER_NOW").param("supplierId", SUPPLIER.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(NINE.get(3).build(A, "COMPANY_ADMIN", P1).param("limit", "0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(NINE.get(5).build(A, "COMPANY_ADMIN", P1).param("productId", P1.toString()).param("limit", "5"))
                .andExpect(status().isOk());
    }

    @Test
    void everyEndpointIsolatesCompanies() throws Exception {
        proCompanyWithResults(A, P1);
        proCompanyWithResults(B, P2);
        // A leaves an audit trail and a saved setting that B must never see
        call(NINE.get(8), A, "COMPANY_ADMIN", P1).andExpect(status().isOk());
        call(NINE.get(7), A, "COMPANY_ADMIN", P1).andExpect(status().isOk());
        String runOfA = text("SELECT id::text FROM forecast_runs WHERE company_id = ? ORDER BY started_at LIMIT 1", A);

        // the product of A does not exist for B: detail and product settings are 404, nothing is written
        call(NINE.get(2), B, "COMPANY_ADMIN", P1).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        call(NINE.get(8), B, "COMPANY_ADMIN", P1).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(count("SELECT count(*) FROM forecast_product_settings WHERE company_id = ?", B)).isZero();

        // lists, runs, settings and audit of B show none of A's rows
        call(NINE.get(0), B, "COMPANY_ADMIN", P2).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(P2.toString()))
                .andExpect(jsonPath("$.run.id").value(
                        text("SELECT id::text FROM forecast_runs WHERE company_id = ?", B)))
                .andExpect(jsonPath("$.settings.version").value(0));
        call(NINE.get(1), B, "COMPANY_ADMIN", P2).andExpect(status().isOk()).andExpect(result -> {
            String csv = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertThat(csv).contains("P-2").doesNotContain("P-1").doesNotContain(P1.toString());
        });
        call(NINE.get(3), B, "COMPANY_ADMIN", P2).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(
                        text("SELECT id::text FROM forecast_runs WHERE company_id = ?", B)));
        call(NINE.get(4), B, "COMPANY_ADMIN", P2).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.updatedByEmail").doesNotExist());
        call(NINE.get(5), B, "COMPANY_ADMIN", P2).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(NINE.get(5).build(B, "COMPANY_ADMIN", P2).param("productId", P1.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        // and the other way round
        call(NINE.get(3), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + runOfA + "')]").exists());
        call(NINE.get(2), A, "COMPANY_ADMIN", P2).andExpect(status().isNotFound());
        call(NINE.get(5), A, "COMPANY_ADMIN", P1).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void snapshotIsRequestedForTheCallersCompanyOnly() throws Exception {
        proCompanyWithResults(A, P1);
        proCompanyWithResults(B, P2);
        clearInvocations(snapshots);

        call(NINE.get(2), B, "COMPANY_ADMIN", P2).andExpect(status().isOk());
        call(NINE.get(2), B, "COMPANY_ADMIN", P1).andExpect(status().isNotFound());
        call(NINE.get(6), B, "COMPANY_ADMIN", P2).andExpect(status().isOk());
        call(NINE.get(8), B, "COMPANY_ADMIN", P2).andExpect(status().isOk());
        call(NINE.get(7), B, "COMPANY_ADMIN", P2).andExpect(status().isOk());

        ArgumentCaptor<UUID> asked = ArgumentCaptor.forClass(UUID.class);
        verify(snapshots, atLeastOnce()).snapshot(asked.capture());
        assertThat(asked.getAllValues()).isNotEmpty().containsOnly(B);
        verify(snapshots, never()).snapshot(A);
    }

    @Test
    void operatorIs403Everywhere() throws Exception {
        proCompanyWithResults(A, P1);
        for (String role : List.of("WAREHOUSE_OPERATOR", "COMPANY_EMPLOYEE", "SOME_UNKNOWN_ROLE")) {
            for (Endpoint e : NINE) {
                call(e, A, role, P1).andExpect(status().isForbidden());
            }
        }
        assertThat(count("SELECT count(*) FROM forecast_runs")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_audit")).isZero();
    }

    @Test
    void salesManagerAndFinanceReadButCannotManage403() throws Exception {
        proCompanyWithResults(A, P1);
        for (String role : List.of("SALES_MANAGER", "COMPANY_FINANCE")) {
            for (Endpoint e : NINE) {
                if (e.manage()) {
                    call(e, A, role, P1).andExpect(status().isForbidden());
                } else {
                    call(e, A, role, P1).andExpect(status().isOk());
                }
            }
        }
        assertThat(count("SELECT count(*) FROM forecast_runs")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM forecast_settings")).isZero();
        assertThat(count("SELECT count(*) FROM forecast_product_settings")).isZero();
    }

    @Test
    void purchaserManages() throws Exception {
        proCompanyWithResults(A, P1);
        for (Endpoint e : NINE) {
            call(e, A, "PURCHASER", P1).andExpect(status().isOk());
        }
        assertThat(text("SELECT requested_by_email FROM forecast_runs WHERE trigger = 'MANUAL'")).isNotBlank();
    }

    @Test
    void ownerAndWarehouseSupervisorManage() throws Exception {
        proCompanyWithResults(A, P1);
        call(NINE.get(8), A, "WAREHOUSE_SUPERVISOR", P1).andExpect(status().isOk());
        call(NINE.get(6), A, "WAREHOUSE_SUPERVISOR", P1).andExpect(status().isOk());
        call(NINE.get(7), A, "COMPANY_ADMIN", P1).andExpect(status().isOk());
    }

    @Test
    void anonymousIs401() throws Exception {
        for (Endpoint e : NINE) {
            mvc.perform(MockMvcRequestBuilders.request(e.method(), BASE + e.path().replace("{P}", P1.toString())))
                    .andExpect(status().isUnauthorized());
        }
    }
}
