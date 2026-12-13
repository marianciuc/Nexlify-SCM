package com.marianciuc.nexifly.users.subscription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;

import com.marianciuc.nexifly.commons.error.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SellerDeliveryClientTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String URL = "http://orders/api/v1/internal/orders/companies/" + COMPANY + "/seller-deliveries";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://orders");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SellerDeliveryClient client = new SellerDeliveryClient(builder.build());

    @Test
    void readsTheOpenSellerCarriedOrders() {
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"openSellerDeliveries\":3}", MediaType.APPLICATION_JSON));

        assertThat(client.openSellerDeliveries(COMPANY)).isEqualTo(3);
    }

    @Test
    void ordersFailureIs503DependencyUnavailable() {
        server.expect(requestTo(URL)).andRespond(withServerError().body("boom at http://10.1.2.3:8082"));

        assertThatThrownBy(() -> client.openSellerDeliveries(COMPANY)).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.getDetail()).isEqualTo("orders is unavailable").doesNotContain("10.1.2.3");
        });
    }

    @Test
    void emptyAnswerIs503() {
        server.expect(requestTo(URL)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.openSellerDeliveries(COMPANY)).isInstanceOf(DomainException.class);
    }
}
