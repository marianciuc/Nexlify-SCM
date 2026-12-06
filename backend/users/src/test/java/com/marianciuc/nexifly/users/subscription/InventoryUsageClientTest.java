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

class InventoryUsageClientTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final InventoryUsageClient client = new InventoryUsageClient(builder.build());

    @Test
    void warehouses_readsCountFromPlanUsage() {
        server.expect(requestTo("http://inventory/api/v1/internal/inventory/plan-usage/" + COMPANY))
                .andRespond(withSuccess("{\"warehouses\":4}", MediaType.APPLICATION_JSON));

        assertThat(client.warehouses(COMPANY)).isEqualTo(4);
    }

    @Test
    void warehouses_inventoryFailure_is503DependencyUnavailable() {
        server.expect(requestTo("http://inventory/api/v1/internal/inventory/plan-usage/" + COMPANY))
                .andRespond(withServerError().body("boom at http://10.1.2.3:8083"));

        assertThatThrownBy(() -> client.warehouses(COMPANY)).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.getDetail()).isEqualTo("inventory is unavailable").doesNotContain("10.1.2.3");
        });
    }
}
