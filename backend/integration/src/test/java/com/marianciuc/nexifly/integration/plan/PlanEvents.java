package com.marianciuc.nexifly.integration.plan;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** {@code CompanyEntitlementsChanged} envelopes as users publishes them on {@code user-events}. */
final class PlanEvents {

    private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    private PlanEvents() {
    }

    static String event(UUID eventId, EntitlementsPayload payload) {
        return MAPPER.writeValueAsString(Map.of("eventId", eventId, "eventType", EntitlementsPayload.EVENT_TYPE,
                "aggregateType", "Company", "payload", payload));
    }

    static String start(UUID company, long version) {
        return event(UUID.randomUUID(),
                new EntitlementsPayload(company, version, "START", List.of(), List.of(), 1, 1, 50));
    }

    static String pro(UUID company, long version) {
        return event(UUID.randomUUID(), new EntitlementsPayload(company, version, "MAGAZYN_PRO", List.of("MARKET"),
                List.of("API", "BIN_LOCATIONS", "FORECAST"), null, 10, null));
    }
}
