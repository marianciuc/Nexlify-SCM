package com.marianciuc.nexifly.users.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.PlanTestCompanies;
import com.marianciuc.nexifly.users.PlanTestCompanies.Company;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** WS-0: plan catalogue, the company's subscription and the downgrade guard over HTTP; inventory is faked. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class SubscriptionApiIT {

    static final String PLATFORM = "00000000-0000-0000-0000-000000000001";
    static final String PLATFORM_ADMIN = "10000000-0000-0000-0000-000000000001";
    static final String BALTYK = "00000000-0000-0000-0000-000000000010";
    static final String PURCHASER = "10000000-0000-0000-0000-000000000012";

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    SubscriptionService subscriptions;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    InventoryUsageClient inventory;

    @BeforeEach
    void noWarehouses() {
        when(inventory.warehouses(any(UUID.class))).thenReturn(1);
    }

    @Test
    void plans_isPublic_andListsThreePlansWithPrices() throws Exception {
        mvc.perform(get("/api/v1/plans")).andExpect(status().isOk())
                .andExpect(jsonPath("$.plans.length()").value(3))
                .andExpect(jsonPath("$.plans[0].code").value("START"))
                .andExpect(jsonPath("$.plans[0].pricePln").value(0))
                .andExpect(jsonPath("$.plans[0].maxUsers").value(1))
                .andExpect(jsonPath("$.plans[1].code").value("MAGAZYN"))
                .andExpect(jsonPath("$.plans[1].pricePln").value(49))
                .andExpect(jsonPath("$.plans[2].code").value("MAGAZYN_PRO"))
                .andExpect(jsonPath("$.plans[2].pricePln").value(129))
                .andExpect(jsonPath("$.plans[2].features.length()").value(3))
                .andExpect(jsonPath("$.modules[?(@.code=='MARKET')].available").value(true))
                .andExpect(jsonPath("$.modules[?(@.code=='TRANSPORT')].available").value(false));
    }

    @Test
    void me_returnsPlanAndUsage() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);

        mvc.perform(get("/api/v1/companies/me/subscription").header("Authorization", c.memberBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("START"))
                .andExpect(jsonPath("$.modules.length()").value(0))
                .andExpect(jsonPath("$.maxWarehouses").value(1))
                .andExpect(jsonPath("$.maxUsers").value(1))
                .andExpect(jsonPath("$.maxDocumentsPerMonth").value(50))
                .andExpect(jsonPath("$.usedUsers").value(1))
                .andExpect(jsonPath("$.changedAt").exists());
    }

    @Test
    void put_requiresCompanyAdmin() throws Exception {
        mvc.perform(put("/api/v1/companies/me/subscription")
                        .header("Authorization", TestJwts.bearer(PURCHASER, BALTYK, "PURCHASER", "BUY"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"MAGAZYN\",\"modules\":[]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void upgrade_emitsEvent() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        int before = events(c.id());

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[\"MARKET\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("MAGAZYN"))
                .andExpect(jsonPath("$.modules[0]").value("MARKET"))
                .andExpect(jsonPath("$.maxUsers").value(3))
                .andExpect(jsonPath("$.usedUsers").value(1));

        assertThat(events(c.id())).isEqualTo(before + 1);
    }

    @Test
    void downgrade_blockedByUsers_is409() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"x@downgrade.pl\",\"name\":\"Jan Test\",\"roles\":[\"WAREHOUSE_OPERATOR\"]}"))
                .andExpect(status().is2xxSuccessful());

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_DOWNGRADE_BLOCKED"))
                .andExpect(jsonPath("$.limit").value("USERS"))
                .andExpect(jsonPath("$.max").value(1))
                .andExpect(jsonPath("$.current").value(2));
        assertThat(subscriptions.entitlements(c.id()).plan()).isEqualTo(Plan.MAGAZYN);
    }

    @Test
    void downgrade_blockedByWarehouses_is409() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN_PRO, Set.of(), true);
        when(inventory.warehouses(c.id())).thenReturn(4);

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_DOWNGRADE_BLOCKED"))
                .andExpect(jsonPath("$.limit").value("WAREHOUSES"))
                .andExpect(jsonPath("$.max").value(3))
                .andExpect(jsonPath("$.current").value(4));
    }

    @Test
    void downgrade_inventoryDown_is503() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN_PRO, Set.of(), true);
        when(inventory.warehouses(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "inventory is down"));

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[]}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(subscriptions.entitlements(c.id()).plan()).isEqualTo(Plan.MAGAZYN_PRO);
    }

    @Test
    void upgrade_withInventoryDown_passes() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        when(inventory.warehouses(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "inventory is down"));

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("MAGAZYN"));
    }

    @Test
    void moduleToggle_onSamePlan_passesEvenWhenOverLimits() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"y@toggle.pl\",\"name\":\"Jan Test\",\"roles\":[\"WAREHOUSE_OPERATOR\"]}"))
                .andExpect(status().is2xxSuccessful());
        subscriptions.change(c.id(), Plan.START, Set.of(), true);   // platform override: 2 users on a 1-user plan
        when(inventory.warehouses(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "inventory is down"));

        change(c, "{\"plan\":\"START\",\"modules\":[\"MARKET\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.modules[0]").value("MARKET"));
    }

    @Test
    void enableTransport_is409_MODULE_NOT_AVAILABLE() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);

        change(c, "{\"plan\":\"START\",\"modules\":[\"TRANSPORT\"]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_AVAILABLE"));
    }

    @Test
    void platformAdmin_canSetAnyPlan() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);
        when(inventory.warehouses(any(UUID.class))).thenReturn(9);

        mvc.perform(put("/api/v1/platform/companies/" + c.id() + "/subscription")
                        .header("Authorization", TestJwts.bearer(PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN", "PLATFORM"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"START\",\"modules\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("START"));

        mvc.perform(put("/api/v1/platform/companies/" + c.id() + "/subscription")
                        .header("Authorization", c.adminBearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"START\",\"modules\":[]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void put_withoutModules_keepsMarket_andEmptyListRemovesIt() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(com.marianciuc.nexifly.commons.plan.PlanModule.MARKET), true);

        change(c, "{\"plan\":\"MAGAZYN\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("MAGAZYN"))
                .andExpect(jsonPath("$.modules[0]").value("MARKET"));
        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":null}").andExpect(status().isOk())
                .andExpect(jsonPath("$.modules[0]").value("MARKET"));

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.modules.length()").value(0));
        assertThat(subscriptions.marketEnabled(c.id())).isFalse();
    }

    @Test
    void platformAdmin_putWithoutModules_keepsMarket_andEmptyListRemovesIt() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(com.marianciuc.nexifly.commons.plan.PlanModule.MARKET), true);
        String admin = TestJwts.bearer(PLATFORM_ADMIN, PLATFORM, "PLATFORM_ADMIN", "PLATFORM");

        mvc.perform(put("/api/v1/platform/companies/" + c.id() + "/subscription").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"MAGAZYN_PRO\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("MAGAZYN_PRO"))
                .andExpect(jsonPath("$.modules[0]").value("MARKET"));

        mvc.perform(put("/api/v1/platform/companies/" + c.id() + "/subscription").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"MAGAZYN_PRO\",\"modules\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modules.length()").value(0));
    }

    @Test
    void put_sameplanAndModules_isNoOp_noEventNoHistory() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[\"MARKET\"]}").andExpect(status().isOk());
        int before = events(c.id());
        Integer history = jdbc.queryForObject("SELECT count(*) FROM company_subscription_history WHERE company_id = ?",
                Integer.class, c.id());

        change(c, "{\"plan\":\"MAGAZYN\",\"modules\":[\"MARKET\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.plan").value("MAGAZYN"))
                .andExpect(jsonPath("$.modules[0]").value("MARKET"));

        assertThat(events(c.id())).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_subscription_history WHERE company_id = ?",
                Integer.class, c.id())).isEqualTo(history);
    }

    private ResultActions change(Company c, String body) throws Exception {
        return mvc.perform(put("/api/v1/companies/me/subscription").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int events(UUID companyId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = ? AND aggregate_id = ?",
                Integer.class, EntitlementsPayload.EVENT_TYPE, companyId);
    }
}
