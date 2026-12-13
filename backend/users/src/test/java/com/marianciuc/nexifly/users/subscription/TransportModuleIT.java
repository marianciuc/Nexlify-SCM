package com.marianciuc.nexifly.users.subscription;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.Plan;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.users.PlanTestCompanies;
import com.marianciuc.nexifly.users.PlanTestCompanies.Company;
import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import com.marianciuc.nexifly.users.domain.Repositories.AppUserRepository;
import com.marianciuc.nexifly.users.subscription.TransportUsageClient.TransportUsage;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** WS-6: the TRANSPORT module (price per vehicle, usage line, switch-off guard, driver seats); logistic is faked. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class TransportModuleIT {

    @Autowired
    MockMvc mvc;
    @Autowired
    AppUserRepository users;
    @Autowired
    SubscriptionService subscriptions;
    @MockitoBean
    TransportUsageClient transport;
    @MockitoBean
    SellerDeliveryClient sellerDeliveries;

    private Company withTransport() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        subscriptions.change(c.id(), Plan.START, Set.of(PlanModule.TRANSPORT), true);
        return c;
    }

    @Test
    void catalogueShowsTransportAvailableWithPrice() throws Exception {
        mvc.perform(get("/api/v1/plans"))
                .andExpect(jsonPath("$.modules[?(@.code=='TRANSPORT')].available").value(true))
                .andExpect(jsonPath("$.modules[?(@.code=='TRANSPORT')].pricePlnPerVehicle").value(39));
    }

    @Test
    void subscriptionShowsTransportUsage() throws Exception {
        Company c = withTransport();
        when(transport.usage(c.id())).thenReturn(new TransportUsage(2, 0, 0));

        mvc.perform(get("/api/v1/companies/me/subscription").header("Authorization", c.memberBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transport.activeVehicles").value(2))
                .andExpect(jsonPath("$.transport.monthlyPln").value(78));
    }

    @Test
    void subscriptionDegradesWhenLogisticIsDown() throws Exception {
        Company c = withTransport();
        when(transport.usage(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "logistic is unavailable"));

        mvc.perform(get("/api/v1/companies/me/subscription").header("Authorization", c.memberBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modules[0]").value("TRANSPORT"))
                .andExpect(jsonPath("$.transport").exists())
                .andExpect(jsonPath("$.transport.activeVehicles").doesNotExist())
                .andExpect(jsonPath("$.transport.monthlyPln").doesNotExist());
    }

    @Test
    void changeResponseSurvivesLogisticDownAfterCommit() throws Exception {
        Company c = PlanTestCompanies.register(mvc, users);
        when(transport.usage(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "logistic is unavailable"));

        // switching ON needs no usage; the response is built after the commit and must not turn into a 503
        change(c, "{\"plan\":\"START\",\"modules\":[\"TRANSPORT\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.modules[0]").value("TRANSPORT"))
                .andExpect(jsonPath("$.transport.activeVehicles").doesNotExist());
    }

    @Test
    void switchOffWithOpenTripIs409() throws Exception {
        Company c = withTransport();
        when(transport.usage(c.id())).thenReturn(new TransportUsage(2, 1, 3));

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_DOWNGRADE_BLOCKED"))
                .andExpect(jsonPath("$.module").value("TRANSPORT"))
                .andExpect(jsonPath("$.openTrips").value(1))
                .andExpect(jsonPath("$.openShipments").value(3));
    }

    @Test
    void switchOffWithoutOpenWorkAllowed() throws Exception {
        Company c = withTransport();
        when(transport.usage(c.id())).thenReturn(new TransportUsage(2, 0, 0));

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.modules.length()").value(0));
    }

    @Test
    void switchOffWithAcceptedSellerCarriedOrdersIs409() throws Exception {
        // WS-6 I3: orders billed as seller-carried have no shipment before payment; the module must stay on for them
        Company c = withTransport();
        when(transport.usage(c.id())).thenReturn(new TransportUsage(2, 0, 0));
        when(sellerDeliveries.openSellerDeliveries(c.id())).thenReturn(2L);

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PLAN_DOWNGRADE_BLOCKED"))
                .andExpect(jsonPath("$.module").value("TRANSPORT"))
                .andExpect(jsonPath("$.openSellerOrders").value(2));
    }

    @Test
    void ordersDownBlocksSwitchOffWith503() throws Exception {
        Company c = withTransport();
        when(transport.usage(c.id())).thenReturn(new TransportUsage(2, 0, 0));
        when(sellerDeliveries.openSellerDeliveries(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "orders is unavailable"));

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void logisticDownBlocksSwitchOffWith503() throws Exception {
        Company c = withTransport();
        when(transport.usage(any(UUID.class))).thenThrow(
                new DomainException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "logistic is unavailable"));

        change(c, "{\"plan\":\"START\",\"modules\":[]}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void driversTakeNoSeat() throws Exception {
        Company c = withTransport();   // START: one seat, taken by the founder
        when(transport.usage(c.id())).thenReturn(new TransportUsage(0, 0, 0));

        invite(c, "d1@seat-fleet.pl", "FLEET_DRIVER").andExpect(status().is2xxSuccessful());
        invite(c, "d2@seat-fleet.pl", "FLEET_DRIVER").andExpect(status().is2xxSuccessful());
        invite(c, "o@seat-fleet.pl", "WAREHOUSE_OPERATOR").andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.current").value(1));
        mvc.perform(get("/api/v1/companies/me/subscription").header("Authorization", c.memberBearer()))
                .andExpect(jsonPath("$.usedUsers").value(1));
    }

    private ResultActions change(Company c, String body) throws Exception {
        return mvc.perform(put("/api/v1/companies/me/subscription").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions invite(Company c, String email, String role) throws Exception {
        return mvc.perform(post("/api/v1/companies/me/users/invitations").header("Authorization", c.adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"name\":\"Jan Test\",\"roles\":[\"%s\"]}".formatted(email, role)));
    }
}
