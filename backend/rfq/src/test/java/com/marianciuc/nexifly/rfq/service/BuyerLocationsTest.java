package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static com.marianciuc.nexifly.rfq.service.RfqFixtures.BUYER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/** Buyer default delivery location from users (best effort): kind DEFAULT, else the first, else empty. */
class BuyerLocationsTest {

    static final String URL = "http://users/api/v1/companies/" + BUYER + "/locations";

    final RestClient.Builder builder = RestClient.builder().baseUrl("http://users");
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    Optional<String> lookup(HttpStatus status, String body) {
        InternalRestClients clients = mock(InternalRestClients.class);
        when(clients.forService("http://users")).thenReturn(builder.build());
        BuyerLocations locations = new BuyerLocations(clients, "http://users");
        var response = withStatus(status);
        if (body != null) {
            response = response.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        server.expect(requestTo(URL)).andRespond(response);
        Optional<String> result = locations.defaultLocationId(BUYER);
        server.verify();
        return result;
    }

    @Test
    void defaultKindWinsOverTheFirstLocation() {
        assertThat(lookup(HttpStatus.OK, """
                [{"id":"loc-1","kind":"BRANCH"},{"id":"loc-2","kind":"default"}]""")).contains("loc-2");
    }

    @Test
    void firstUsableLocationWhenNoneIsDefaultSkippingBlankAndObjectIds() {
        assertThat(lookup(HttpStatus.OK, """
                {"content":[{"id":""},{"id":{"x":1}},{"kind":"BRANCH"},{"id":"loc-3"},{"id":"loc-4"}]}"""))
                .contains("loc-3");
    }

    @Test
    void emptyListOrEmptyBodyGivesNothing() {
        assertThat(lookup(HttpStatus.OK, "[]")).isEmpty();
        server.reset();
        assertThat(lookup(HttpStatus.OK, null)).isEmpty();
    }

    @Test
    void refusedOrUnreachableUsersGivesNothing() {
        assertThat(lookup(HttpStatus.FORBIDDEN, "{\"code\":\"FORBIDDEN\"}")).isEmpty();
        server.reset();
        assertThat(lookup(HttpStatus.SERVICE_UNAVAILABLE, null)).isEmpty();
    }
}
