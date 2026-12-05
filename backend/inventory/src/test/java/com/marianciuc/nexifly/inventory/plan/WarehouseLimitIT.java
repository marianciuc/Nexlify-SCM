package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class WarehouseLimitIT extends IntegrationTestBase {

    @Autowired
    EntitlementsListener listener;

    private ResultActions create(UUID company, String code) throws Exception {
        return mvc.perform(as(post("/api/v1/warehouses"), company, "COMPANY_ADMIN", "SELL")
                .content("{\"code\":\"%s\",\"name\":\"Magazyn %s\",\"address\":\"ul. Testowa 1\"}".formatted(code, code)));
    }

    @Test
    void start_secondWarehouse_is402() throws Exception {
        UUID company = UUID.randomUUID();
        create(company, "ST1").andExpect(status().is2xxSuccessful());
        create(company, "ST2").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limit").value("WAREHOUSES"))
                .andExpect(jsonPath("$.max").value(1))
                .andExpect(jsonPath("$.current").value(1));
    }

    @Test
    void magazyn_fourthWarehouse_is402() throws Exception {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(company, 1, List.of("MARKET")));
        create(company, "MG1").andExpect(status().is2xxSuccessful());
        create(company, "MG2").andExpect(status().is2xxSuccessful());
        create(company, "MG3").andExpect(status().is2xxSuccessful());
        create(company, "MG4").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.limit").value("WAREHOUSES"))
                .andExpect(jsonPath("$.max").value(3))
                .andExpect(jsonPath("$.current").value(3));
    }

    @Test
    void pro_isUnlimited() throws Exception {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.pro(company, 1, List.of("MARKET")));
        for (int i = 1; i <= 5; i++) {
            create(company, "PR" + i).andExpect(status().is2xxSuccessful());
        }
    }

    @Test
    void twoParallelCreates_onStart_onlyOnePasses() throws Exception {
        UUID company = UUID.randomUUID();
        CountDownLatch go = new CountDownLatch(1);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (String code : List.of("PA1", "PA2")) {
            calls.add(() -> {
                go.await();
                return create(company, code).andReturn().getResponse().getStatus();
            });
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = calls.stream().map(pool::submit).toList();
            go.countDown();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
        }
        assertThat(statuses).containsExactlyInAnyOrder(200, 402);
    }

    @Test
    void planUsage_reportsCountsAndLimits() throws Exception {
        UUID company = UUID.randomUUID();
        listener.onMessage(PlanEvents.magazyn(company, 1, List.of("MARKET")));
        create(company, "PU1").andExpect(status().is2xxSuccessful());
        create(company, "PU2").andExpect(status().is2xxSuccessful());

        mvc.perform(as(get("/api/v1/inventory/plan-usage"), company, "WAREHOUSE_SUPERVISOR", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouses").value(2))
                .andExpect(jsonPath("$.maxWarehouses").value(3))
                .andExpect(jsonPath("$.documentsThisMonth").value(0))
                .andExpect(jsonPath("$.maxDocumentsPerMonth").doesNotExist())
                .andExpect(jsonPath("$.period").value(YearMonth.now(ZoneId.of("Europe/Warsaw")).toString()));

        // a company without a projection row reports the START limits
        mvc.perform(as(get("/api/v1/inventory/plan-usage"), UUID.randomUUID(), "COMPANY_ADMIN", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouses").value(0))
                .andExpect(jsonPath("$.maxWarehouses").value(1))
                .andExpect(jsonPath("$.maxDocumentsPerMonth").value(50));

        mvc.perform(get("/api/v1/internal/inventory/plan-usage/{companyId}", company)
                        .header("Authorization", TestJwts.system()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouses").value(2));
    }

    @Test
    void internalPlanUsage_requiresSystemIdentity() throws Exception {
        mvc.perform(as(get("/api/v1/internal/inventory/plan-usage/{companyId}", AGRO), AGRO, "COMPANY_ADMIN", "SELL"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/internal/inventory/plan-usage/{companyId}", AGRO)
                        .header("Authorization", TestJwts.system()).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouses").isNumber());
    }
}
