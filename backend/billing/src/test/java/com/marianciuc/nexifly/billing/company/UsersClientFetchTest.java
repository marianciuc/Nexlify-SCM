package com.marianciuc.nexifly.billing.company;

import java.util.UUID;

import com.marianciuc.nexifly.billing.BillingFixtures;
import com.marianciuc.nexifly.billing.config.BillingProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** {@code GET /api/v1/companies/{id}/billing-profile}: every failure mode degrades to "unknown" (empty). */
class UsersClientFetchTest {

    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final String URL = "http://users:8081/api/v1/companies/" + ID + "/billing-profile";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://users:8081");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final InternalRestClients clients = mock(InternalRestClients.class);

    private UsersClient client(String baseUrl) {
        when(clients.forServiceAsSystem(anyString())).thenReturn(builder.build());
        BillingProperties defaults = BillingFixtures.props();
        BillingProperties props = new BillingProperties(defaults.platform(), defaults.commission(), defaults.payments(),
                new BillingProperties.Users(baseUrl), defaults.finance());
        return new UsersClient(props, JsonMapper.builder().build(), clients);
    }

    @Test
    void readsTheProfileWithAliasesAndAPlainAddress() {
        UsersClient users = client("http://users:8081");
        server.expect(requestTo(URL)).andExpect(method(org.springframework.http.HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"legalName":" Pomorze Bud ","taxId":"5840000002","address":"ul. Długa 5, Gdańsk",
                         "bankAccount":"PL11","billingEmail":"f@pomorze.pl","riskTier":"HIGH","verificationStatus":"VERIFIED",
                         "verifiedAt":"not-a-date"}""", MediaType.APPLICATION_JSON));

        CompanyProfile p = users.fetchBillingProfile(ID).orElseThrow();

        assertThat(p.getName()).isEqualTo("Pomorze Bud");
        assertThat(p.getNip()).isEqualTo("5840000002");
        assertThat(p.getAddress()).isEqualTo("ul. Długa 5, Gdańsk");
        assertThat(p.getIban()).isEqualTo("PL11");
        assertThat(p.getEmail()).isEqualTo("f@pomorze.pl");
        assertThat(p.getKybRisk()).isEqualTo("HIGH");
        assertThat(p.isKybVerified()).isTrue();
        assertThat(p.getVerifiedAt()).isNull(); // unparsable date is ignored
        server.verify();
    }

    @Test
    void addressObjectWithOnlyCityAndAnUnknownRiskKeepTheDefaults() {
        UsersClient users = client("http://users:8081");
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"name":"Stalex","nip":"1","address":{"city":"Gdynia"},"kybRisk":"EXTREME","verified":false}""",
                MediaType.APPLICATION_JSON));

        CompanyProfile p = users.fetchBillingProfile(ID).orElseThrow();

        assertThat(p.getAddress()).isEqualTo("Gdynia");
        assertThat(p.getKybRisk()).isEqualTo("MEDIUM");
        assertThat(p.isKybVerified()).isFalse();
    }

    @Test
    void notFoundServerErrorAndGarbageAreEmpty() {
        UsersClient users = client("http://users:8081");
        server.expect(requestTo(URL)).andRespond(withResourceNotFound());
        assertThat(users.fetchBillingProfile(ID)).isEmpty();
        server.reset();

        server.expect(requestTo(URL)).andRespond(withServerError());
        assertThat(users.fetchBillingProfile(ID)).isEmpty();
        server.reset();

        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{oops"));
        assertThat(users.fetchBillingProfile(ID)).isEmpty();
    }

    @Test
    void disabledClientNeverCallsUsers() {
        UsersClient users = client(" ");

        assertThat(users.fetchBillingProfile(ID)).isEmpty();
        server.verify(); // no expectations, no requests
    }
}
