package com.marianciuc.nexifly.inventory.plan;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.inventory.common.JsonText;

/** {@code CompanyEntitlementsChanged} envelopes as users publishes them on {@code user-events}. */
final class PlanEvents {

    private PlanEvents() {
    }

    static String event(UUID eventId, EntitlementsPayload payload) {
        return JsonText.write(Map.of("eventId", eventId, "eventType", EntitlementsPayload.EVENT_TYPE,
                "aggregateType", "Company", "payload", payload));
    }

    static String start(UUID company, long version) {
        return event(UUID.randomUUID(), new EntitlementsPayload(company, version, "START", List.of(), List.of(), 1, 1, 50));
    }

    static String magazyn(UUID company, long version, List<String> modules) {
        return event(UUID.randomUUID(), new EntitlementsPayload(company, version, "MAGAZYN", modules, List.of(), 3, 3, null));
    }

    static String pro(UUID company, long version, List<String> modules) {
        return event(UUID.randomUUID(), new EntitlementsPayload(company, version, "MAGAZYN_PRO", modules,
                List.of("API", "BIN_LOCATIONS", "FORECAST"), null, 10, null));
    }
}
