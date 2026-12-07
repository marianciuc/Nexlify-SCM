package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Base of the settlement integration tests (WS-4): everything of {@link DirectInvoiceItBase} (real PostgreSQL, a fresh
 * seller company per test, JWT helpers) plus a clock the test moves by hand, a statement counter, and the money
 * reconciliation that runs after every test. Later tasks extend this class and never fork it. The inventory
 * references client is a mock ({@link #refs}); {@link #counterparty} stubs it.
 */
@Import(SettlementItBase.Wiring.class)
abstract class SettlementItBase extends DirectInvoiceItBase {

    /** The test clock (primary, so every service reads dates from it) and the JDBC statement counter. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        @Primary
        MutableClock settlementTestClock() {
            return new MutableClock();
        }

        @Bean
        static StatementCounter statementCounter() {
            return new StatementCounter();
        }
    }

    @MockitoBean InventoryRefsClient refs;
    @Autowired MutableClock clock;
    @Autowired StatementCounter statements;
    @Autowired TransactionTemplate tx;

    /** Sets the clock to 10:00 Warsaw time on {@code day}. */
    void today(LocalDate day) {
        clock.set(day.atTime(10, 0).atZone(NexlifyTime.ZONE).toInstant());
    }

    /**
     * A counterparty of the test's seller company: makes the mocked inventory client know it (ACTIVE, 14 days, a
     * fixed address) and returns its id. Restub {@code refs.counterparty(seller, id)} to change or hide it.
     */
    UUID counterparty(String name, String nip, boolean customer, boolean supplier) {
        return counterparty(seller, name, nip, customer, supplier);
    }

    /** As above for another company. */
    UUID counterparty(UUID company, String name, String nip, boolean customer, boolean supplier) {
        UUID id = UUID.randomUUID();
        when(refs.counterparty(eq(company), eq(id))).thenReturn(Optional.of(new CounterpartyData(id, name, null, nip,
                "ul. Długa 5", "80-001", "Gdańsk", "PL", customer, supplier, "ACTIVE", 14)));
        return id;
    }

    /** POST of {@code json} to {@code path} (relative to the billing API base) by the test's seller company with the given roles; the parsed body. */
    JsonNode postJson(String path, String json, String roles) throws Exception {
        String url = path.startsWith(BASE) ? path : BASE + path;
        return body(mvc.perform(as(post(url), seller, roles).contentType(MediaType.APPLICATION_JSON).content(json)));
    }

    @AfterEach
    void reconciled() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).as("money reconciliation").isEmpty();
    }
}
