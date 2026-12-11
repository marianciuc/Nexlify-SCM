package com.marianciuc.nexifly.notification.routing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.notification.config.NotificationProperties;

import tools.jackson.databind.json.JsonMapper;

/** WS-6 §5.10: recipients of logistics events come from the payload parties, never from the envelope tenant. */
class PartnerCarrierRecipientsTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");

    private final JsonMapper json = JsonMapper.builder().build();
    private final NotificationRouter router = new NotificationRouter(
            new NotificationProperties(null, null, true, null, PLATFORM));

    private DomainEvent event(UUID tenant, String type, String payload) {
        return new DomainEvent(UUID.randomUUID(), "logistics-events", type, tenant, json.readTree(payload));
    }

    private String payload(String carrier, String kind, String extra) {
        return """
                {"orderId":"%s","orderNumber":"ZAM/1","shipmentNumber":"DW/2026/12/0001","kind":"ORDER",
                 "buyerCompanyId":"%s","sellerCompanyId":"%s"%s%s}""".formatted(UUID.randomUUID(), BUYER, PARTNER,
                carrier == null ? "" : ",\"carrierCompanyId\":\"" + carrier + "\",\"carrierKind\":\"" + kind + "\"",
                extra);
    }

    @Test
    void partnerCarriedOrderNotifiesPartiesOnce() {
        List<NotificationIntent> out = router.route(event(PARTNER, "ShipmentDelivered",
                payload(PARTNER.toString(), "PARTNER", ",\"inFull\":true")));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(BUYER, PARTNER);

        List<NotificationIntent> failed = router.route(event(PARTNER, "ShipmentDeliveryFailed",
                payload(PARTNER.toString(), "PARTNER", ",\"stage\":\"DELIVERY\",\"willRetry\":true")));
        assertThat(failed).extracting(NotificationIntent::companyId).containsExactly(BUYER, PARTNER)
                .doesNotContain(PLATFORM);
    }

    @Test
    void platformCarriedOrderUnchanged() {
        String body = payload(PLATFORM.toString(), "PLATFORM", ",\"stage\":\"DELIVERY\",\"willRetry\":true");
        List<NotificationIntent> out = router.route(event(PLATFORM, "ShipmentDeliveryFailed", body));
        assertThat(out).extracting(NotificationIntent::companyId).containsExactly(BUYER, PARTNER, PLATFORM);

        // events published before WS-6 carry no carrier fields: still platform
        List<NotificationIntent> old = router.route(event(PLATFORM, "ShipmentDeliveryFailed",
                payload(null, null, ",\"stage\":\"DELIVERY\",\"willRetry\":true")));
        assertThat(old).extracting(NotificationIntent::companyId).containsExactly(BUYER, PARTNER, PLATFORM);
    }

    @Test
    void carrierStaffRoutesOnlyForPlatformCarrier() {
        String run = "{\"planningRunId\":\"7\",\"trips\":2,\"unassigned\":0,\"carrierCompanyId\":\"%s\",\"carrierKind\":\"%s\"}";
        assertThat(router.route(event(PARTNER, "PlanningRunCompleted", run.formatted(PARTNER, "PARTNER")))).isEmpty();
        assertThat(router.route(event(PLATFORM, "PlanningRunCompleted", run.formatted(PLATFORM, "PLATFORM"))))
                .extracting(NotificationIntent::companyId).containsExactly(PLATFORM);

        String risk = ",\"risk\":\"HIGH\"";
        assertThat(router.route(event(PARTNER, "DeliveryRiskChanged", payload(PARTNER.toString(), "PARTNER", risk))))
                .extracting(NotificationIntent::companyId).containsExactly(BUYER);
        assertThat(router.route(event(PLATFORM, "SealMismatchDetected", payload(PLATFORM.toString(), "PLATFORM", ""))))
                .extracting(NotificationIntent::companyId).containsExactly(PLATFORM, BUYER);
    }
}
