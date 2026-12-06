package com.marianciuc.nexifly.users.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.users.PlanTestCompanies;
import com.marianciuc.nexifly.users.PlanTestCompanies.Company;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.AppUser;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** WS-1: {@code GET /companies/me/users/directory}: id and name of the caller's company members, nothing else. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class UserDirectoryIT {

    private static final String URL = "/api/v1/companies/me/users/directory";

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    com.marianciuc.nexifly.users.subscription.SubscriptionService subscriptions;

    private Company company() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), com.marianciuc.nexifly.commons.plan.Plan.MAGAZYN, java.util.Set.of(), true);
        return c;
    }

    private String operator(Company c) {
        return TestJwts.bearer(UUID.randomUUID().toString(), c.id().toString(), "WAREHOUSE_OPERATOR", "");
    }

    private UUID invite(Company c, String email, String name) throws Exception {
        String body = mvc.perform(post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"name\":\"%s\",\"roles\":[\"WAREHOUSE_OPERATOR\"]}".formatted(email, name)))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    @Test
    void warehouseOperatorSeesIdAndNameOfOwnCompanyMembersIncludingDeactivatedOnes() throws Exception {
        Company c = company();
        UUID jan = invite(c, "jan" + c.id() + "@dir.pl", "Jan Kowalski");
        mvc.perform(post("/api/v1/companies/me/users/" + jan + "/deactivate").header("Authorization", c.adminBearer()))
                .andExpect(status().is2xxSuccessful());

        String body = mvc.perform(get(URL).header("Authorization", operator(c))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.id=='%s')].name".formatted(jan)).value("Jan Kowalski"))
                .andExpect(jsonPath("$[?(@.id=='%s')].name".formatted(c.founderId())).value("Ala Nowa"))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> rows = JsonPath.read(body, "$");
        assertThat(rows).allSatisfy(row -> assertThat(row.keySet()).containsExactlyInAnyOrder("id", "name"));
    }

    @Test
    void nameFallsBackToTheEmailLocalPartWhenNoNameIsStored() throws Exception {
        Company c = company();
        UUID nameless = invite(c, "brak.nazwy@dir.pl", "Tymczasowo Nazwany");
        AppUser u = users.findById(nameless).orElseThrow();
        u.setFullName("");
        users.save(u);

        mvc.perform(get(URL).header("Authorization", operator(c))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='%s')].name".formatted(nameless)).value("brak.nazwy"));
    }

    @Test
    void anotherCompanysUsersAreNeverReturned() throws Exception {
        Company a = company();
        Company b = company();
        UUID foreign = invite(b, "obcy" + b.id() + "@dir.pl", "Obcy Pracownik");

        String body = mvc.perform(get(URL).header("Authorization", operator(a))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(foreign.toString()).doesNotContain(b.founderId().toString())
                .doesNotContain("Obcy Pracownik");
        assertThat((List<?>) JsonPath.read(body, "$")).hasSize(1);
    }

    @Test
    void unauthenticatedCallIsRejected() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }
}
