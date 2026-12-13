package com.marianciuc.nexifly.logistic.carrier;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** WS-6 §5.8: the local TRANSPORT projection fed by {@code user-events}. */
class LogisticEntitlementsIT extends LogisticIntegrationTestBase {

    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    UserEventsListener listener;
    @Autowired
    ObjectMapper mapper;

    @Test
    @DisplayName("noRowIsStart")
    void noRowIsStart() {
        UUID company = UUID.randomUUID();
        assertThat(entitlements.forCompany(company).modules()).isEmpty();
        assertThat(entitlements.transportEnabled(company)).isFalse();
    }

    @Test
    @DisplayName("newerVersionApplies")
    void newerVersionApplies() {
        UUID company = UUID.randomUUID();
        assertThat(listener.handle(event(UUID.randomUUID(), company, 1, List.of()))).isTrue();
        assertThat(entitlements.transportEnabled(company)).isFalse();
        assertThat(listener.handle(event(UUID.randomUUID(), company, 2, List.of("TRANSPORT")))).isTrue();
        assertThat(entitlements.transportEnabled(company)).isTrue();
        // the same version again (another event) is applied too: version >= stored
        assertThat(listener.handle(event(UUID.randomUUID(), company, 2, List.of("TRANSPORT")))).isTrue();
    }

    @Test
    @DisplayName("olderVersionIgnored")
    void olderVersionIgnored() {
        UUID company = UUID.randomUUID();
        listener.handle(event(UUID.randomUUID(), company, 5, List.of("TRANSPORT")));
        assertThat(listener.handle(event(UUID.randomUUID(), company, 4, List.of()))).isFalse();
        assertThat(entitlements.transportEnabled(company)).isTrue();
    }

    @Test
    @DisplayName("replayedEventAppliedOnce")
    void replayedEventAppliedOnce() {
        UUID company = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String message = event(eventId, company, 3, List.of("TRANSPORT"));
        assertThat(listener.handle(message)).isTrue();
        jdbc.update("UPDATE company_entitlements SET modules = '' WHERE company_id = ?", company);
        assertThat(listener.handle(message)).isFalse();
        assertThat(entitlements.transportEnabled(company)).isFalse();
    }

    @Test
    @DisplayName("otherEventTypesReturnFalse")
    void otherEventTypesReturnFalse() {
        String other = mapper.writeValueAsString(Map.of("eventId", UUID.randomUUID(), "eventType", "UserCreated",
                "payload", Map.of("userId", UUID.randomUUID())));
        assertThat(listener.handle(other)).isFalse();
        assertThat(listener.handle("not json")).isFalse();
        assertThat(listener.handle("{\"eventType\":\"CompanyEntitlementsChanged\"}")).isFalse();
    }

    @Test
    @DisplayName("lockForCompanyCreatesStartRow")
    void lockForCompanyCreatesStartRow() {
        UUID company = UUID.randomUUID();
        tx.executeWithoutResult(s -> assertThat(entitlements.lockForCompany(company).modules()).isEmpty());
        assertThat(jdbc.queryForObject("SELECT version FROM company_entitlements WHERE company_id = ?", Long.class, company))
                .isZero();
    }

    private String event(UUID eventId, UUID company, long version, List<String> modules) {
        return mapper.writeValueAsString(Map.of("eventId", eventId, "eventType", EntitlementsPayload.EVENT_TYPE,
                "aggregateType", "Company", "payload",
                new EntitlementsPayload(company, version, modules.isEmpty() ? "START" : "MAGAZYN", modules, List.of(), 3, 3, null)));
    }
}
