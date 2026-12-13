package com.marianciuc.nexifly.users.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.PlanTestCompanies;
import com.marianciuc.nexifly.users.PlanTestCompanies.Company;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.subscription.SubscriptionService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** WS-6: FLEET_MANAGER / FLEET_DRIVER need CARRY, which a company gets only from the TRANSPORT module. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class EmployeeFleetRolesTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    SubscriptionService subscriptions;
    @Autowired
    JdbcTemplate jdbc;

    private Company withTransport() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.TRANSPORT), true);
        return c;
    }

    @Test
    void fleetRolesAllowedWithTransport() throws Exception {
        Company c = withTransport();
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(PlanModule.TRANSPORT), true);   // a manager takes a seat
        invite(c, "m@fleet-ok.pl", "FLEET_MANAGER").andExpect(status().is2xxSuccessful());
        invite(c, "d@fleet-ok.pl", "FLEET_DRIVER").andExpect(status().is2xxSuccessful());
    }

    @Test
    void fleetRolesRejectedWithoutTransport() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        invite(c, "m@fleet-no.pl", "FLEET_MANAGER").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED_FOR_COMPANY"));
        invite(c, "d@fleet-no.pl", "FLEET_DRIVER").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED_FOR_COMPANY"));
    }

    @Test
    void platformRolesStillRejectedForCompanies() throws Exception {
        Company c = withTransport();
        invite(c, "p@fleet-plat.pl", "LOGISTICS_PLANNER").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED_FOR_COMPANY"));
        invite(c, "q@fleet-plat.pl", "DRIVER").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED_FOR_COMPANY"));
    }

    @Test
    void inviteFleetDriverUsesExistingPath() throws Exception {
        Company c = withTransport();
        String body = invite(c, "kierowca@fleet-evt.pl", "FLEET_DRIVER").andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));

        assertThat(lastEvent("UserInvited", id, "roles")).isEqualTo("[\"FLEET_DRIVER\"]");
        assertThat(lastEvent("UserInvited", id, "status")).isEqualTo("INVITED");

        String token = users.findById(id).orElseThrow().getInviteToken();
        mvc.perform(post("/api/v1/auth/invitations/" + token + "/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"Demo1234!\"}")).andExpect(status().is2xxSuccessful());
        assertThat(lastEvent("UserRolesChanged", id, "status")).isEqualTo("ACTIVE");

        mvc.perform(post("/api/v1/companies/me/users/" + id + "/deactivate").header("Authorization", c.adminBearer()))
                .andExpect(status().is2xxSuccessful());
        assertThat(lastEvent("UserRolesChanged", id, "status")).isEqualTo("DEACTIVATED");
    }

    @Test
    void addingAnotherRoleToADriverRechecksTheSeatLimit() throws Exception {
        Company c = withTransport();   // START: one seat, taken by the founder
        String body = invite(c, "d@fleet-seat.pl", "FLEET_DRIVER").andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));

        mvc.perform(put("/api/v1/companies/me/users/" + id + "/roles").header("Authorization", c.adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"FLEET_DRIVER\",\"WAREHOUSE_OPERATOR\"]}"))
                .andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"));
    }

    private String lastEvent(String type, UUID userId, String field) {
        return jdbc.queryForObject("""
                SELECT payload->'payload'->>? FROM outbox_events WHERE event_type = ? AND aggregate_id = ?
                ORDER BY seq DESC LIMIT 1""", String.class, field, type, userId);
    }

    private ResultActions invite(Company c, String email, String role) throws Exception {
        return mvc.perform(post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"name\":\"Jan Test\",\"roles\":[\"%s\"]}".formatted(email, role)));
    }
}
