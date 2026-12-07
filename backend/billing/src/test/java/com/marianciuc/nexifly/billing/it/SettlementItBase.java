package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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

    // ------------------------------------------------------------------------------------------ cash desk helpers

    static final String FINANCE = "COMPANY_FINANCE";

    /** {@code method} of {@code path} (relative to the billing API base) with a JSON body as the seller with {@code roles}. */
    ResultActions send(MockHttpServletRequestBuilder b, Object body, String roles) throws Exception {
        MockHttpServletRequestBuilder r = as(b, seller, roles);
        if (body != null) {
            r.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : json.writeValueAsString(body));
        }
        return mvc.perform(r);
    }

    /** Creates a register of the seller (by the finance role) and returns its id. */
    String cashRegister(String code, LocalDate openingDate, String openingBalance) throws Exception {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("code", code);
        in.put("name", "Kasa " + code);
        in.put("openingDate", openingDate.toString());
        in.put("openingBalance", openingBalance);
        JsonNode r = body(send(post(BASE + "/cash-registers"), in, FINANCE));
        assertThat(r.has("id")).as("register created: " + r).isTrue();
        return r.get("id").asString();
    }

    /** A cash document of purpose OTHER (no counterparty) as a mutable body: {@code IN} = KP, {@code OUT} = KW. */
    static Map<String, Object> cash(String direction, String registerId, String amount, LocalDate date) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("direction", direction);
        in.put("method", "CASH");
        in.put("purpose", "OTHER");
        in.put("amount", amount);
        in.put("date", date.toString());
        in.put("registerId", registerId);
        in.put("description", "Dokument testowy");
        return in;
    }

    /** A bank transfer of purpose COUNTERPARTY as a mutable body. */
    static Map<String, Object> transfer(String direction, UUID counterpartyId, String amount, LocalDate date) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("direction", direction);
        in.put("method", "BANK_TRANSFER");
        in.put("purpose", "COUNTERPARTY");
        in.put("amount", amount);
        in.put("date", date.toString());
        in.put("counterpartyId", counterpartyId.toString());
        in.put("description", "Zapłata");
        return in;
    }

    /** POST of a payment by the finance role. */
    ResultActions pay(Map<String, Object> in) throws Exception {
        return send(post(BASE + "/payment-journal"), in, FINANCE);
    }

    /** POST of a payment that must be created; its view. */
    JsonNode paid(Map<String, Object> in) throws Exception {
        JsonNode r = body(pay(in));
        assertThat(r.has("number")).as("payment created: " + r).isTrue();
        return r;
    }

    ResultActions cancelPayment(String id, String reason) throws Exception {
        return send(post(BASE + "/payment-journal/{id}/cancel", id), Map.of("reason", reason), FINANCE);
    }

    /** Payment rows of the seller. */
    int paymentRows() {
        return jdbc.queryForObject("SELECT count(*) FROM payment_entries WHERE company_id = ?", Integer.class, seller);
    }

    /** Numbering rows of the seller (any series). */
    int settlementSequences() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(last_no), 0) FROM settlement_sequences WHERE company_id = ?",
                Integer.class, seller);
    }

    /** Finance audit actions of the seller, sorted by name (the test clock stands still, so `at` does not order them). */
    List<String> auditActions() {
        return jdbc.queryForList("SELECT action FROM finance_audit WHERE company_id = ? ORDER BY action", String.class,
                seller);
    }

    @AfterEach
    void reconciled() {
        assertThat(SettlementReconciliation.mismatches(jdbc)).as("money reconciliation").isEmpty();
    }
}
