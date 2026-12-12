package com.marianciuc.nexifly.logistic.carrier;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.planning.PlanningViews;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** WS-6 §5.7 / §5.16: driver profiles of partner fleets built from {@code user-events}, through the listener. */
class DriverAccountsIT extends LogisticIntegrationTestBase {

    static final Instant T1 = Instant.parse("2026-12-10T08:00:00Z");
    static final Instant T2 = Instant.parse("2026-12-10T09:00:00Z");
    static final Instant T3 = Instant.parse("2026-12-10T10:00:00Z");

    @Autowired
    UserEventsListener listener;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    DriverRepository drivers;
    @Autowired
    TripRepository trips;
    @Autowired
    PlanningViews views;
    @Autowired
    Json json;

    @Test
    @DisplayName("inviteCreatesInvitedProfile")
    void inviteCreatesInvitedProfile() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        assertThat(listener.handle(event("UserInvited", user, company, "Jan.Kowalski@Mega.test", List.of("FLEET_DRIVER"),
                "INVITED", T1, "boss@mega.test"))).isTrue();
        Map<String, Object> row = profile(user);
        assertThat(row).containsEntry("carrier_company_id", company).containsEntry("email", "jan.kowalski@mega.test")
                .containsEntry("name", "Jan Kowalski").containsEntry("phone", "600100200")
                .containsEntry("status", "INVITED").containsEntry("source", "ACCOUNT");
        assertThat(row.get("slug")).isEqualTo("drv-jankowalski");
    }

    @Test
    @DisplayName("slugIsUniquePerCarrier")
    void slugIsUniquePerCarrier() {
        UUID company = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        listener.handle(event("UserInvited", a, company, "jan@one.test", List.of("FLEET_DRIVER"), "INVITED", T1, null));
        listener.handle(event("UserInvited", b, company, "jan@two.test", List.of("FLEET_DRIVER"), "INVITED", T1, null));
        assertThat(profile(a).get("slug")).isEqualTo("drv-jan");
        assertThat(profile(b).get("slug")).isEqualTo("drv-jan2");
    }

    @Test
    @DisplayName("activationActivates")
    void activationActivates() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "INVITED", T1, null));
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "ACTIVE", T2, null))).isTrue();
        assertThat(profile(user)).containsEntry("status", "ACTIVE");
    }

    @Test
    @DisplayName("roleRemovedDeactivates")
    void roleRemovedDeactivates() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("SALES_MANAGER"),
                "ACTIVE", T2, null))).isTrue();
        assertThat(profile(user)).containsEntry("status", "INACTIVE");
    }

    @Test
    @DisplayName("deactivationDeactivates")
    void deactivationDeactivates() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "DEACTIVATED", T2, null))).isTrue();
        assertThat(profile(user)).containsEntry("status", "INACTIVE");
    }

    @Test
    @DisplayName("replayAfterDeactivationStaysInactive")
    void replayAfterDeactivationStaysInactive() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        String active = event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null);
        listener.handle(active);
        listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "DEACTIVATED", T2,
                null));
        assertThat(profile(user)).containsEntry("status", "INACTIVE");

        // the very same event delivered again (same event id)
        assertThat(listener.handle(active)).isFalse();
        // the older state under a new event id (replay from a re-published outbox, reordered delivery)
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "ACTIVE", T1, null))).isFalse();
        // an event of the same instant never reactivates either
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "ACTIVE", T2, null))).isFalse();
        assertThat(profile(user)).containsEntry("status", "INACTIVE");

        // a really newer ACTIVE event reactivates
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "ACTIVE", T3, null))).isTrue();
        assertThat(profile(user)).containsEntry("status", "ACTIVE");
    }

    @Test
    @DisplayName("platformUserWithFleetDriverIgnored")
    void platformUserWithFleetDriverIgnored() {
        UUID user = UUID.randomUUID();
        assertThat(listener.handle(event("UserInvited", user, CARRIER, "p@nexlify.test", List.of("FLEET_DRIVER"), "ACTIVE",
                T1, null))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE user_id = ?", Integer.class, user)).isZero();
        assertThat(listener.handle(event("UserInvited", UUID.randomUUID(), null, "n@x.test", List.of("FLEET_DRIVER"),
                "ACTIVE", T1, null))).isFalse();
    }

    @Test
    @DisplayName("userBoundToOtherCarrierNotMoved")
    void userBoundToOtherCarrierNotMoved() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, first, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        assertThat(listener.handle(event("UserRolesChanged", user, second, "a@other.test", List.of("FLEET_DRIVER"),
                "DEACTIVATED", T2, null))).isFalse();
        assertThat(profile(user)).containsEntry("carrier_company_id", first).containsEntry("status", "ACTIVE")
                .containsEntry("email", "a@mega.test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE carrier_company_id = ?", Integer.class, second))
                .isZero();
    }

    @Test
    @DisplayName("handRecordedProfileOfTheSameCarrierIsLinked")
    void handRecordedProfileOfTheSameCarrierIsLinked() {
        UUID company = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID mine = hand(company, "b@mega.test");
        UUID foreign = hand(other, "b@mega.test");
        UUID user = UUID.randomUUID();
        assertThat(listener.handle(event("UserInvited", user, company, "B@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1,
                null))).isTrue();
        assertThat(profile(user)).containsEntry("id", mine);
        assertThat(jdbc.queryForObject("SELECT user_id FROM drivers WHERE id = ?", UUID.class, foreign)).isNull();
    }

    @Test
    @DisplayName("emailOfAnotherAccountDoesNotPoisonTheEvent")
    void emailOfAnotherAccountDoesNotPoisonTheEvent() {
        UUID company = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        listener.handle(event("UserInvited", first, company, "same@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        // the e-mail was reused by another account of the carrier: ignored, no exception (no endless redelivery)
        assertThat(listener.handle(event("UserInvited", second, company, "SAME@mega.test", List.of("FLEET_DRIVER"),
                "INVITED", T2, null))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE user_id = ?", Integer.class, second)).isZero();
        assertThat(profile(first)).containsEntry("status", "ACTIVE");
    }

    @Test
    @DisplayName("eventWithoutOccurredAtNeverBeatsStoredState")
    void eventWithoutOccurredAtNeverBeatsStoredState() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "DEACTIVATED", T2,
                null));
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "ACTIVE", null, null))).isFalse();
        assertThat(profile(user)).containsEntry("status", "INACTIVE");
    }

    @Test
    @DisplayName("deactivationWinsAnEqualInstant")
    void deactivationWinsAnEqualInstant() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        assertThat(listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"),
                "DEACTIVATED", T1, null))).isTrue();
        assertThat(profile(user)).containsEntry("status", "INACTIVE");
    }

    @Test
    @DisplayName("auditRowsWritten")
    void auditRowsWritten() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "INVITED", T1,
                "boss@mega.test"));
        listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T2, null));
        listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "DEACTIVATED", T3,
                "boss@mega.test"));
        String id = profile(user).get("id").toString();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT action, entity_type, entity_id, actor_email, after::text AS after FROM fleet_audit
                WHERE carrier_company_id = ? ORDER BY at, id""", company);
        assertThat(rows).extracting(r -> r.get("action")).containsExactlyInAnyOrder("DRIVER_LINKED", "DRIVER_UPDATED",
                "DRIVER_DEACTIVATED");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("entity_type")).isEqualTo("DRIVER");
            assertThat(r.get("entity_id")).isEqualTo(id);
            assertThat(r.get("actor_email")).isEqualTo("system");
        });
        Map<String, Map<String, Object>> byAction = new java.util.HashMap<>();
        rows.forEach(r -> byAction.put((String) r.get("action"), r));
        assertThat(byAction.get("DRIVER_LINKED").get("after").toString()).contains("\"changedBy\"").contains("boss@mega.test");
        assertThat(byAction.get("DRIVER_UPDATED").get("after").toString()).contains("\"changedBy\"").contains("users")
                .contains("ACTIVE");
        assertThat(byAction.get("DRIVER_DEACTIVATED").get("after").toString()).contains("boss@mega.test");
    }

    @Test
    @DisplayName("deactivatedDriverKeepsFutureTripFlagged")
    void deactivatedDriverKeepsFutureTripFlagged() {
        UUID company = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        listener.handle(event("UserInvited", user, company, "a@mega.test", List.of("FLEET_DRIVER"), "ACTIVE", T1, null));
        DriverEn driver = drivers.findByUserId(user).orElseThrow();
        TripEn trip = new TripEn();
        trip.setId(UUID.randomUUID());
        trip.setNumber("TW-" + suffix());
        trip.setCarrierCompanyId(company);
        trip.setTripDate(java.time.LocalDate.now().plusDays(3));
        trip.setStatus(TripStatus.APPROVED);
        trip.setPlate("KR " + suffix());
        trip.setVehicleTypeCode("VAN_3_5T");
        trip.setVehicleDescription("Bus");
        trip.setDriverId(driver.getId());
        trip.setDriverName(driver.getName());
        trip.setDepotCode("KRK");
        trips.saveAndFlush(trip);
        assertThat(view(trip).driverInactive()).isNull();

        listener.handle(event("UserRolesChanged", user, company, "a@mega.test", List.of(), "ACTIVE", T2, null));
        PlanningDtos.Trip view = view(trip);
        assertThat(view.driverInactive()).isTrue();
        assertThat(view.driver()).as("still assigned, not unassigned").isEqualTo(driver.getName());
        assertThat(trips.findById(trip.getId()).orElseThrow().getDriverId()).isEqualTo(driver.getId());
        assertThat(drivers.findById(driver.getId()).orElseThrow().getStatus()).isEqualTo(DriverStatus.INACTIVE);
        assertThat(json.write(view)).contains("\"driverInactive\":true");
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private PlanningDtos.Trip view(TripEn trip) {
        return tx.execute(s -> views.trip(trips.findById(trip.getId()).orElseThrow()));
    }

    private UUID hand(UUID carrier, String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO drivers (id, slug, carrier_company_id, name, phone, email, status) VALUES "
                + "(?, ?, ?, 'Hand', '1', ?, 'INVITED')", id, "hand-" + suffix(), carrier, email);
        return id;
    }

    private Map<String, Object> profile(UUID user) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM drivers WHERE user_id = ?", user);
        assertThat(rows).as("profile of user %s", user).hasSize(1);
        return rows.getFirst();
    }

    private String event(String type, UUID user, UUID company, String email, List<String> roles, String status,
                         Instant occurredAt, String changedBy) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("userId", user);
        payload.put("companyId", company);
        payload.put("email", email);
        payload.put("roles", roles);
        payload.put("active", "ACTIVE".equals(status));
        payload.put("status", status);
        payload.put("name", "Jan Kowalski");
        payload.put("phone", "600100200");
        if (changedBy != null) {
            payload.put("changedByEmail", changedBy);
        }
        Map<String, Object> envelope = new java.util.LinkedHashMap<>(Map.of("eventId", UUID.randomUUID(), "eventType",
                type, "eventVersion", 1, "producer", "users", "aggregateType", "User", "aggregateId", user,
                "payload", payload));
        if (occurredAt != null) {
            envelope.put("occurredAt", occurredAt.toString());
        }
        return mapper.writeValueAsString(envelope);
    }
}
