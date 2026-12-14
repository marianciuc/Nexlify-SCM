package com.marianciuc.nexifly.inventory;

import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;

import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full-context integration tests against a Testcontainers PostgreSQL with all migrations and the {@code local}
 * seed (demo tenants). Requests go through the real resource-server chain with test-key JWTs. Kafka listeners and the outbox relay
 * are off; outbox rows can be asserted in the {@code outbox_events} table.
 *
 * <p>One container and one Spring context are shared by every subclass (do not add {@code @MockitoBean} etc. that
 * would fork the context). Tests mutate the shared seed: create your own data or assert relatively.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "inventory.orders-url=http://127.0.0.1:1"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Tag("integration")
public abstract class IntegrationTestBase {

    public static final UUID AGRO = UUID.fromString("00000000-0000-0000-0000-000000000020");
    public static final UUID MEGA = UUID.fromString("00000000-0000-0000-0000-000000000030");
    public static final UUID BALTYK = UUID.fromString("00000000-0000-0000-0000-000000000010");
    public static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=inventory");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected MockMvc mvc;

    /** Request with a Keycloak-shaped test JWT ({@link TestJwts}) of {@code company} and the given roles. */
    protected static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, UUID company,
                                                      String roles, String capabilities) {
        return builder.header("Authorization", TestJwts.bearer(USER.toString(), company.toString(), roles, capabilities))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON);
    }

    protected static MockHttpServletRequestBuilder seller(MockHttpServletRequestBuilder builder) {
        return as(builder, AGRO, "SALES_MANAGER,COMPANY_ADMIN", "SELL");
    }

    protected static MockHttpServletRequestBuilder warehouse(MockHttpServletRequestBuilder builder) {
        return as(builder, AGRO, "WAREHOUSE_SUPERVISOR,WAREHOUSE_OPERATOR", "SELL");
    }

    protected static MockHttpServletRequestBuilder buyer(MockHttpServletRequestBuilder builder) {
        return as(builder, BALTYK, "PURCHASER", "BUY");
    }

    protected static MockHttpServletRequestBuilder moderator(MockHttpServletRequestBuilder builder) {
        return as(builder, PLATFORM, "CATALOG_MODERATOR,PLATFORM_ADMIN", "PLATFORM");
    }

    protected static MockHttpServletRequestBuilder get(String url, Object... vars) {
        return MockMvcRequestBuilders.get(url, vars);
    }

    protected static MockHttpServletRequestBuilder post(String url, Object... vars) {
        return MockMvcRequestBuilders.post(url, vars);
    }

    protected static MockHttpServletRequestBuilder put(String url, Object... vars) {
        return MockMvcRequestBuilders.put(url, vars);
    }

    protected static MockHttpServletRequestBuilder patch(String url, Object... vars) {
        return MockMvcRequestBuilders.patch(url, vars);
    }
}
