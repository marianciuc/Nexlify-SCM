package com.marianciuc.nexifly.users.company;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import com.marianciuc.nexifly.commons.plan.Plan;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** WS-0: the plan's user limit counts ACTIVE + INVITED users and is enforced by the backend (402 PLAN_LIMIT_EXCEEDED). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class UserLimitIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    SubscriptionService subscriptions;

    @Test
    void start_secondInvitation_is402() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);

        invite(c, "second@limit.pl").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limit").value("USERS"))
                .andExpect(jsonPath("$.max").value(1))
                .andExpect(jsonPath("$.current").value(1));
    }

    @Test
    void magazyn_allowsThreeUsers_fourthIs402() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);

        invite(c, "a@magazyn.pl").andExpect(status().is2xxSuccessful());
        invite(c, "b@magazyn.pl").andExpect(status().is2xxSuccessful());
        invite(c, "c@magazyn.pl").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.max").value(3))
                .andExpect(jsonPath("$.current").value(3));
    }

    @Test
    void deactivatedUser_freesSeat_reactivationAtLimitIs402() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);
        UUID first = inviteId(c, "first@seat.pl");
        invite(c, "second@seat.pl").andExpect(status().is2xxSuccessful());

        mvc.perform(post("/api/v1/companies/me/users/" + first + "/deactivate").header("Authorization", c.adminBearer()))
                .andExpect(status().is2xxSuccessful());
        invite(c, "third@seat.pl").andExpect(status().is2xxSuccessful());

        mvc.perform(post("/api/v1/companies/me/users/" + first + "/activate").header("Authorization", c.adminBearer()))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limit").value("USERS"));
    }

    @Test
    void twoParallelInvitations_onlyOnePasses() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.MAGAZYN, Set.of(), true);
        invite(c, "seed@parallel.pl").andExpect(status().is2xxSuccessful());   // 2 of 3 seats taken

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<CompletableFuture<Integer>> runs = List.of("p1@parallel.pl", "p2@parallel.pl").stream()
                    .map(email -> CompletableFuture.supplyAsync(() -> {
                        try {
                            start.await();
                            return invite(c, email).andReturn().getResponse().getStatus();
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    }, pool))
                    .toList();
            start.countDown();
            List<Integer> statuses = runs.stream().map(f -> {
                try {
                    return f.get(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();

            assertThat(statuses.stream().filter(s -> s >= 200 && s < 300)).hasSize(1);
            assertThat(statuses).contains(402);
        } finally {
            pool.shutdownNow();
        }
    }

    private ResultActions invite(Company c, String email) throws Exception {
        return mvc.perform(post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"name\":\"Jan Test\",\"roles\":[\"WAREHOUSE_OPERATOR\"]}".formatted(email)));
    }

    private UUID inviteId(Company c, String email) throws Exception {
        String body = invite(c, email).andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }
}
