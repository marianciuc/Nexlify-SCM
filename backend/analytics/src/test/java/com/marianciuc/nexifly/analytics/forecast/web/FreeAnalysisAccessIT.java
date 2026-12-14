package com.marianciuc.nexifly.analytics.forecast.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.AgeBucket;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot.ProductStock;
import com.marianciuc.nexifly.analytics.forecast.service.ForecastServiceItBase;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.test.TestJwts;

/**
 * Stock health, product sales, purchase prices and costs work on every plan (spec §7.3, plan Review Focus 4): roles
 * decide, the FORECAST gate does not apply, and the company always comes from the token.
 */
@AutoConfigureMockMvc
class FreeAnalysisAccessIT extends ForecastServiceItBase {

    static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000c0c3");
    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final String BASE = "/api/v1/analytics";
    static final Instant IN = Instant.parse("2026-11-10T10:00:00Z");

    static final List<String> FREE = List.of("/stock-health", "/products/{P}/sales", "/purchase-prices",
            "/purchase-prices/{P}", "/costs");

    @Autowired
    MockMvc mvc;

    @BeforeEach
    void stubSnapshots() {
        when(snapshots.snapshot(A)).thenReturn(snap(stockWithAge(P1, "P-1", 5)));
        when(snapshots.snapshot(B)).thenReturn(snap(stockWithAge(P2, "P-2", 7)));
        when(snapshots.snapshot(C)).thenReturn(snap(stockWithAge(P1, "P-1", 3)));
    }

    static ProductStock stockWithAge(UUID id, String sku, int available) {
        return new ProductStock(id, sku, sku, "szt.", "G", "ACTIVE", available, 0, 0, available, 0,
                new BigDecimal("10.00"), null, List.of(new AgeBucket("D0_30", available, new BigDecimal("10.00"))),
                null, null, List.of(), null);
    }

    /** Company data: a sale, a market order and a purchase of {@code product}. */
    void data(UUID company, UUID product) {
        sale(company, product, IN, 4);
        jdbc.update("""
                INSERT INTO direct_purchase_lines (document_id, product_id, company_id, supplier_id, supplier_name,
                    warehouse_id, document_number, purchase_order_id, purchase_order_number, order_date, sent_at,
                    posted_at, quantity, amount_net)
                VALUES (?, ?, ?, ?, 'Dostawca', ?, 'PZ/1', ?, 'ZZ/1', '2026-11-01', ?, ?, 10, 100.00)""",
                UUID.randomUUID(), product, company, SUPPLIER, UUID.randomUUID(), UUID.randomUUID(),
                Timestamp.from(IN.minusSeconds(5 * 86400)), Timestamp.from(IN));
    }

    ResultActions get(String path, UUID company, String roles, UUID product, String query) throws Exception {
        return mvc.perform(request(path, company, roles, product, query));
    }

    MockHttpServletRequestBuilder request(String path, UUID company, String roles, UUID product, String query) {
        return MockMvcRequestBuilders.get(BASE + path.replace("{P}", product.toString()) + query)
                .header("Authorization", TestJwts.bearer(USER.toString(), company.toString(), roles, "SELL"))
                .accept(MediaType.APPLICATION_JSON);
    }

    @Test
    void startCompanyGets200OnEveryFreeEndpoint() throws Exception {
        startPlan(C);
        data(C, P1);
        for (String path : FREE) {
            get(path, C, "COMPANY_ADMIN", P1, "").andExpect(status().isOk());
        }
        get("/stock-health", C, "COMPANY_ADMIN", P1, "").andExpect(jsonPath("$.deadStockDays").value(90))
                .andExpect(jsonPath("$.items[0].productId").value(P1.toString()))
                .andExpect(jsonPath("$.ageing.length()").value(5));
        get("/purchase-prices", C, "COMPANY_ADMIN", P1, "?from=2026-11-01&to=2026-11-30")
                .andExpect(jsonPath("$.items[0].lastPrice").value("10.0000"))
                .andExpect(jsonPath("$.items[0].lastSupplier.name").value("Dostawca"));
        get("/costs", C, "COMPANY_ADMIN", P1, "?from=2026-11-01&to=2026-11-30")
                .andExpect(jsonPath("$.items[0].channel").value("DIRECT"))
                .andExpect(jsonPath("$.items[0].revenueNet").value("40.00"));
        get("/products/{P}/sales", C, "COMPANY_ADMIN", P1, "?weeks=8")
                .andExpect(jsonPath("$.weeks.length()").value(8));
        // the same company is still locked out of the forecast
        get("/replenishment", C, "COMPANY_ADMIN", P1, "").andExpect(status().isPaymentRequired());
    }

    @Test
    void companyWithoutAnyPlanRowIsStartAndAlsoGets200() throws Exception {
        data(C, P1);
        for (String path : FREE) {
            get(path, C, "COMPANY_ADMIN", P1, "").andExpect(status().isOk());
        }
    }

    @Test
    void freeEndpointsIsolateCompanies() throws Exception {
        startPlan(A);
        forecastPlan(B);
        data(A, P1);
        data(B, P2);

        // B asks about A's product
        get("/products/{P}/sales", B, "COMPANY_ADMIN", P1, "").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        get("/purchase-prices/{P}", B, "COMPANY_ADMIN", P1, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.receipts.length()").value(0))
                .andExpect(jsonPath("$.suppliers.length()").value(0))
                .andExpect(jsonPath("$.cheapestSupplierId").doesNotExist());
        // lists of B hold nothing of A
        get("/stock-health", B, "COMPANY_ADMIN", P2, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(P2.toString()));
        get("/purchase-prices", B, "COMPANY_ADMIN", P2, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].productId").value(P2.toString()))
                .andExpect(jsonPath("$.spendByMonth.length()").value(1))
                .andExpect(jsonPath("$.spendByMonth[0].amountNet").value("100.00"));
        get("/costs", B, "COMPANY_ADMIN", P2, "").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[?(@.productId == '" + P1 + "')]").isEmpty());
        // a supplier filter does not reach across companies either
        get("/purchase-prices", B, "COMPANY_ADMIN", P2, "?supplierId=" + UUID.randomUUID())
                .andExpect(jsonPath("$.items.length()").value(0));
        // and the other way round
        get("/products/{P}/sales", A, "COMPANY_ADMIN", P2, "").andExpect(status().isNotFound());
        get("/purchase-prices/{P}", A, "COMPANY_ADMIN", P1, "").andExpect(jsonPath("$.receipts.length()").value(1));
        // the snapshot is only ever requested for the caller's company
        verify(snapshots, never()).snapshot(C);
        verify(snapshots, never()).snapshot(UUID.fromString("00000000-0000-0000-0000-000000000000"));
    }

    @Test
    void stockHealthRequestsTheSnapshotOfTheCallersCompanyOnly() throws Exception {
        get("/stock-health", B, "COMPANY_ADMIN", P2, "").andExpect(status().isOk());
        verify(snapshots).snapshot(B);
        verify(snapshots, never()).snapshot(A);
        verify(snapshots, never()).snapshot(C);
    }

    @Test
    void operatorIs403() throws Exception {
        data(A, P1);
        for (String role : List.of("WAREHOUSE_OPERATOR", "COMPANY_EMPLOYEE", "SOME_UNKNOWN_ROLE")) {
            for (String path : FREE) {
                get(path, A, role, P1, "").andExpect(status().isForbidden());
            }
        }
        verify(snapshots, never()).snapshot(any());
    }

    @Test
    void everyReadRoleIsAllowed() throws Exception {
        data(A, P1);
        for (String role : List.of("COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR", "SALES_MANAGER", "COMPANY_FINANCE")) {
            for (String path : FREE) {
                get(path, A, role, P1, "").andExpect(status().isOk());
            }
        }
    }

    @Test
    void purchaserHasNoCostsAndNoStockValues() throws Exception {
        data(A, P1);
        // costs and margins are 403 for a purchaser, the other four screens stay open
        get("/costs", A, "PURCHASER", P1, "").andExpect(status().isForbidden());
        for (String path : List.of("/stock-health", "/products/{P}/sales", "/purchase-prices",
                "/purchase-prices/{P}")) {
            get(path, A, "PURCHASER", P1, "").andExpect(status().isOk());
        }
        // stock health: quantities stay, every monetary value is null
        get("/stock-health", A, "PURCHASER", P1, "").andExpect(jsonPath("$.items[0].available").value(5))
                .andExpect(jsonPath("$.items[0].valueNet").doesNotExist())
                .andExpect(jsonPath("$.items[0].ageing[0].qty").value(5))
                .andExpect(jsonPath("$.items[0].ageing[0].valueNet").doesNotExist())
                .andExpect(jsonPath("$.ageing[0].valueNet").doesNotExist())
                .andExpect(jsonPath("$.totals.valueNet").doesNotExist())
                .andExpect(jsonPath("$.totals.deadValueNet").doesNotExist())
                .andExpect(jsonPath("$.totals.available").value(5));
        // a user with a cost role next to PURCHASER still sees them, as does the owner
        get("/stock-health", A, "PURCHASER,COMPANY_FINANCE", P1, "")
                .andExpect(jsonPath("$.items[0].valueNet").value("10.00"));
        get("/stock-health", A, "COMPANY_ADMIN", P1, "").andExpect(jsonPath("$.items[0].valueNet").value("10.00"))
                .andExpect(jsonPath("$.totals.valueNet").value("10.00"));
    }

    @Test
    void queryErrorsAre400AndInventoryDownIs503() throws Exception {
        data(A, P1);
        for (String bad : List.of("/stock-health?deadDays=29", "/stock-health?deadDays=366",
                "/stock-health?deadDays=abc", "/products/{P}/sales?weeks=3", "/products/{P}/sales?weeks=157",
                "/purchase-prices?from=2026-13-01", "/purchase-prices?from=2026-12-08&to=2026-12-01",
                "/purchase-prices?from=2020-01-01", "/purchase-prices?supplierId=not-a-uuid",
                "/costs?to=yesterday", "/costs?from=2020-01-01&to=2026-12-08")) {
            String path = bad.substring(0, bad.indexOf('?'));
            String query = bad.substring(bad.indexOf('?'));
            get(path, A, "COMPANY_ADMIN", P1, query).andExpect(status().isBadRequest());
        }
        get("/stock-health", A, "COMPANY_ADMIN", P1, "?deadDays=29").andExpect(jsonPath("$.code")
                .value("VALIDATION_FAILED"));
        get("/purchase-prices/not-a-uuid", A, "COMPANY_ADMIN", P1, "").andExpect(status().isBadRequest());

        when(snapshots.snapshot(A)).thenThrow(new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE,
                HttpStatus.SERVICE_UNAVAILABLE, "inventory is unavailable"));
        get("/stock-health", A, "COMPANY_ADMIN", P1, "").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        // the other four do not need the live stock
        get("/purchase-prices", A, "COMPANY_ADMIN", P1, "").andExpect(status().isOk());
        get("/costs", A, "COMPANY_ADMIN", P1, "").andExpect(status().isOk());
    }

    @Test
    void anonymousIs401() throws Exception {
        for (String path : FREE) {
            mvc.perform(MockMvcRequestBuilders.get(BASE + path.replace("{P}", P1.toString())))
                    .andExpect(status().isUnauthorized());
        }
    }
}
