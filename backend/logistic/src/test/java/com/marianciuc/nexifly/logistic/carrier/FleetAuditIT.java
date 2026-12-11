package com.marianciuc.nexifly.logistic.carrier;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.IllegalTransactionStateException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** WS-6 §5.16: who changed what and when, through the real security chain and database. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "logistics.partner.min-run-interval=PT0S")
class FleetAuditIT extends LogisticIntegrationTestBase {

    private static final String L = "/api/v1/logistics";
    private static final String VAN = "VAN_3_5T";

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    FleetAudit audit;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    TripRepository trips;
    @Autowired
    DriverRepository drivers;
    @Autowired
    ShipmentRepository shipments;

    /** One carrier with a signed-in fleet manager. */
    record Fleet(UUID company, String email, String token, String tag) {
    }

    record Answer(int status, JsonNode body) {
    }

    private Fleet partner(String email) {
        UUID company = UUID.randomUUID();
        entitlements.apply(new EntitlementsPayload(company, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        String token = TestJwts.builder().userId(UUID.randomUUID()).companyId(company).roles("FLEET_MANAGER")
                .capabilities("CARRY", "SELL").email(email).bearer();
        return new Fleet(company, email, token, suffix());
    }

    private Fleet platform(String email) {
        String token = TestJwts.builder().userId(UUID.randomUUID()).companyId(CARRIER).roles("LOGISTICS_PLANNER")
                .capabilities("CARRY", "PLATFORM").email(email).bearer();
        return new Fleet(CARRIER, email, token, suffix());
    }

    private Answer call(Fleet f, HttpMethod method, String path, String body) throws Exception {
        var request = MockMvcRequestBuilders.request(method, java.net.URI.create(L + path))
                .header("Authorization", f.token()).accept(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
        String text = r.getContentAsString(UTF_8);
        return new Answer(r.getStatus(), text.isBlank() ? mapper.createArrayNode() : mapper.readTree(text));
    }

    private JsonNode ok(Answer a) {
        assertThat(a.status()).as(a.body().toString()).isEqualTo(200);
        return a.body();
    }

    private JsonNode history(Fleet f, String query) throws Exception {
        return ok(call(f, HttpMethod.GET, "/audit" + query, null));
    }

    /** Depot {@code KRK-tag} of the fleet, created through the API (itself audited). */
    private String depot(Fleet f) throws Exception {
        String code = "D" + f.tag();
        ok(call(f, HttpMethod.POST, "/depots", "{\"name\":\"" + code + " · Baza\",\"address\":\"ul. Testowa 1\","
                + "\"coordinates\":\"50.06, 19.94\"}"));
        return code;
    }

    private String vehicleBody(String plate, String depot) {
        return "{\"plate\":\"" + plate + "\",\"typeCode\":\"" + VAN + "\",\"depot\":\"" + depot + "\"}";
    }

    @Test
    @DisplayName("vehicleLifecycleAudited")
    void vehicleLifecycleAudited() throws Exception {
        Fleet f = partner("flm@partner.test");
        String depot = depot(f);
        String plate = "KR " + f.tag().substring(0, 4);
        String renamed = "KR " + f.tag().substring(0, 3) + "Z";
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(plate, depot)));
        String slug = VehicleEn.slugOf(plate);
        ok(call(f, HttpMethod.PUT, "/vehicles/" + slug, vehicleBody(renamed, depot)));
        String newSlug = VehicleEn.slugOf(renamed);
        ok(call(f, HttpMethod.POST, "/vehicles/" + newSlug + "/retire", null));

        JsonNode rows = history(f, "?entityType=VEHICLE");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).get("action").asText()).isEqualTo("VEHICLE_RETIRED");
        assertThat(rows.get(1).get("action").asText()).isEqualTo("VEHICLE_UPDATED");
        assertThat(rows.get(2).get("action").asText()).isEqualTo("VEHICLE_CREATED");
        for (JsonNode row : rows) {
            assertThat(row.get("actorEmail").asText()).isEqualTo("flm@partner.test");
            assertThat(row.get("entityType").asText()).isEqualTo("VEHICLE");
            assertThat(row.get("at").asText()).matches("\\d{4}-\\d\\d-\\d\\dT.*[+-]\\d\\d:\\d\\d");
            assertThat(row.get("id").asText()).isNotBlank();
        }
        JsonNode created = rows.get(2);
        String vehicleId = vehicles.findByCarrierCompanyIdAndPlate(f.company(), renamed).orElseThrow().getId().toString();
        for (JsonNode row : rows) {
            assertThat(row.get("entityId").asText()).isEqualTo(vehicleId);
        }
        assertThat(created.get("entityLabel").asText()).isEqualTo(plate);
        assertThat(created.get("before").isNull()).isTrue();
        assertThat(fieldNames(created.get("after"))).containsExactly("plate", "typeCode", "depot", "status");
        assertThat(created.get("after").get("status").asText()).isEqualTo("AVAILABLE");

        JsonNode updated = rows.get(1);
        assertThat(updated.get("before").toString()).isEqualTo("{\"plate\":\"" + plate + "\"}");
        assertThat(updated.get("after").toString()).isEqualTo("{\"plate\":\"" + renamed + "\"}");

        JsonNode retired = rows.get(0);
        assertThat(retired.get("before").toString()).isEqualTo("{\"status\":\"AVAILABLE\"}");
        assertThat(retired.get("after").toString()).isEqualTo("{\"status\":\"RETIRED\"}");

        // the depot creation is a row of its own type
        JsonNode depots = history(f, "?entityType=DEPOT");
        assertThat(depots).hasSize(1);
        assertThat(depots.get(0).get("action").asText()).isEqualTo("DEPOT_SAVED");
        assertThat(depots.get(0).get("entityId").asText()).isEqualTo(depotId(f.company(), depot));
    }

    private String depotId(UUID carrier, String code) {
        return jdbc.queryForObject("SELECT id::text FROM depots WHERE carrier_company_id = ? AND code = ?", String.class,
                carrier, code);
    }

    @Test
    @DisplayName("historySurvivesRenameAndResolvesSlugCodeOrUuid")
    void historySurvivesRename() throws Exception {
        Fleet f = partner("flm@partner.test");
        Fleet other = partner("other@partner.test");
        String depot = depot(f);
        String otherDepot = depot(other);
        String plate = "KR " + f.tag().substring(0, 4);
        String renamed = "KR " + f.tag().substring(0, 3) + "Z";
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(plate, depot)));
        ok(call(f, HttpMethod.PUT, "/vehicles/" + VehicleEn.slugOf(plate), vehicleBody(renamed, depot)));
        String uuid = vehicles.findByCarrierCompanyIdAndPlate(f.company(), renamed).orElseThrow().getId().toString();

        assertThat(actions(history(f, "?entityType=VEHICLE&entityId=" + VehicleEn.slugOf(renamed))))
                .containsExactly("VEHICLE_UPDATED", "VEHICLE_CREATED");
        assertThat(actions(history(f, "?entityType=VEHICLE&entityId=" + uuid))).hasSize(2);
        assertThat(history(f, "?entityType=VEHICLE&entityId=" + VehicleEn.slugOf(plate))).isEmpty();

        // depot: rename changes the code, the history stays under the row
        String newName = depot + "X · Baza";
        ok(call(f, HttpMethod.PUT, "/depots/" + depot, "{\"name\":\"" + newName + "\",\"address\":\"ul. Testowa 1\","
                + "\"coordinates\":\"50.06, 19.94\"}"));
        assertThat(actions(history(f, "?entityType=DEPOT&entityId=" + depot + "X"))).containsExactly("DEPOT_SAVED", "DEPOT_SAVED");
        assertThat(actions(history(f, "?entityType=DEPOT&entityId=" + depotId(f.company(), depot + "X")))).hasSize(2);

        // foreign slug, code and UUID give an empty list
        assertThat(history(other, "?entityType=VEHICLE&entityId=" + VehicleEn.slugOf(renamed))).isEmpty();
        assertThat(history(other, "?entityType=VEHICLE&entityId=" + uuid)).isEmpty();
        assertThat(history(other, "?entityType=DEPOT&entityId=" + depot + "X")).isEmpty();
        assertThat(history(f, "?entityType=DEPOT&entityId=" + otherDepot)).isEmpty();
        assertThat(history(f, "?entityId=" + depotId(other.company(), otherDepot))).isEmpty();
    }

    @Test
    @DisplayName("scopeWithoutEmailStillAudits")
    void scopeWithoutEmailStillAudits() {
        UUID carrier = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        CarrierScope noEmail = new CarrierScope(carrier, CarrierKind.PARTNER, actor, null);
        CarrierScope blank = new CarrierScope(carrier, CarrierKind.PARTNER, actor, " ");
        CarrierScope nobody = new CarrierScope(carrier, CarrierKind.PARTNER, null, " ");
        tx.executeWithoutResult(st -> {
            audit.record(noEmail, "DEPOT_SAVED", "DEPOT", "1", "a", null, java.util.Map.of("name", "a"));
            audit.record(blank, "DEPOT_SAVED", "DEPOT", "2", "b", null, java.util.Map.of("name", "b"));
            audit.record(nobody, "DEPOT_SAVED", "DEPOT", "3", "c", null, java.util.Map.of("name", "c"));
        });
        assertThat(jdbc.queryForList("SELECT actor_email FROM fleet_audit WHERE carrier_company_id = ? ORDER BY entity_id",
                String.class, carrier)).containsExactly(actor.toString(), actor.toString(), "unknown");
    }

    @Test
    @DisplayName("noOpSaveWritesNoRow")
    void noOpSaveWritesNoRow() throws Exception {
        Fleet f = partner("flm@partner.test");
        String depot = depot(f);
        String plate = "KR " + f.tag().substring(0, 4);
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(plate, depot)));
        String slug = VehicleEn.slugOf(plate);
        ok(call(f, HttpMethod.PUT, "/vehicles/" + slug, vehicleBody(plate, depot)));
        ok(call(f, HttpMethod.PUT, "/depots/" + depot, "{\"name\":\"" + depot + " · Baza\",\"address\":\"ul. Testowa 1\","
                + "\"coordinates\":\"50.06, 19.94\"}"));
        String rates = "{\"overnightAllowance\":181,\"secondDriverPerHour\":46,\"overtimeFactor\":1.6}";
        ok(call(f, HttpMethod.PUT, "/planning/settings/crew-rates", rates));
        ok(call(f, HttpMethod.PUT, "/planning/settings/crew-rates", rates));
        // a retire of a retired vehicle is a no-op too
        ok(call(f, HttpMethod.POST, "/vehicles/" + slug + "/retire", null));
        ok(call(f, HttpMethod.POST, "/vehicles/" + slug + "/retire", null));

        assertThat(actions(history(f, ""))).containsExactlyInAnyOrder("DEPOT_SAVED", "VEHICLE_CREATED",
                "CREW_RATES_UPDATED", "VEHICLE_RETIRED");

        // a real depot change writes the changed fields only
        ok(call(f, HttpMethod.PUT, "/depots/" + depot, "{\"name\":\"" + depot + " · Baza\",\"address\":\"ul. Nowa 2\","
                + "\"coordinates\":\"50.06, 19.94\"}"));
        JsonNode depots = history(f, "?entityType=DEPOT");
        assertThat(depots).hasSize(2);
        assertThat(depots.get(0).get("before").toString()).isEqualTo("{\"address\":\"ul. Testowa 1\"}");
        assertThat(depots.get(0).get("after").toString()).isEqualTo("{\"address\":\"ul. Nowa 2\"}");
    }

    @Test
    @DisplayName("paramsAndCrewRatesAudited")
    void paramsAndCrewRatesAudited() throws Exception {
        Fleet f = partner("flm@partner.test");
        String depot = depot(f);
        String params = "{\"timeLimitS\":5,\"depot\":\"" + depot + "\",\"vehicleTypes\":[\"VAN\"],\"includeBackhauls\":true}";
        ok(call(f, HttpMethod.PUT, "/planning/params", params));
        ok(call(f, HttpMethod.PUT, "/planning/params", params));
        ok(call(f, HttpMethod.PUT, "/planning/params", params.replace("\"timeLimitS\":5", "\"timeLimitS\":6")));
        ok(call(f, HttpMethod.PUT, "/planning/settings/crew-rates",
                "{\"overnightAllowance\":181,\"secondDriverPerHour\":45,\"overtimeFactor\":1.5}"));

        JsonNode rows = history(f, "?entityType=PARAMS");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("action").asText()).isEqualTo("PARAMS_UPDATED");
        assertThat(rows.get(0).get("before").toString()).isEqualTo("{\"timeLimitS\":5}");
        assertThat(rows.get(0).get("after").toString()).isEqualTo("{\"timeLimitS\":6}");
        assertThat(fieldNames(rows.get(1).get("after"))).containsExactly("timeLimitS", "depot", "vehicleTypes",
                "includeBackhauls");

        JsonNode crew = history(f, "?entityType=CREW_RATES");
        assertThat(crew).hasSize(1);
        assertThat(crew.get(0).get("action").asText()).isEqualTo("CREW_RATES_UPDATED");
        assertThat(fieldNames(crew.get(0).get("after"))).containsExactly("overnightAllowance");
        assertThat(crew.get(0).get("before").get("overnightAllowance").decimalValue()).isEqualByComparingTo("180");
        assertThat(crew.get(0).get("after").get("overnightAllowance").decimalValue()).isEqualByComparingTo("181");
    }

    @Test
    @DisplayName("runRequestedRecordsRequester")
    void runRequestedRecordsRequester() throws Exception {
        Fleet f = partner("transport@megatrade.pl");
        String depot = depot(f);
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody("KR " + f.tag().substring(0, 4), depot)));
        LocalDate day = LocalDate.now().plusDays(60);
        shipment(f.company(), "DP-" + f.tag(), day);

        Answer started = call(f, HttpMethod.POST, "/planning/runs", "{\"date\":\"" + day + "\"}");
        assertThat(started.status()).as(started.body().toString()).isEqualTo(200);
        String runId = started.body().get("id").asText();
        assertThat(started.body().get("requestedByEmail").asText()).isEqualTo("transport@megatrade.pl");
        assertThat(started.body().has("decidedByEmail")).isFalse();

        JsonNode rows = history(f, "?entityType=RUN");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("action").asText()).isEqualTo("RUN_REQUESTED");
        assertThat(rows.get(0).get("entityId").asText()).isEqualTo(runId);
        assertThat(rows.get(0).get("actorEmail").asText()).isEqualTo("transport@megatrade.pl");
        assertThat(jdbc.queryForObject("SELECT requested_by_email FROM planning_runs WHERE id = ?", String.class,
                Long.valueOf(runId))).isEqualTo("transport@megatrade.pl");
        jdbc.update("UPDATE planning_runs SET status = 'REJECTED' WHERE id = ?", Long.valueOf(runId));
    }

    @Test
    @DisplayName("runApproveRecordsDecider")
    void runApproveRecordsDecider() throws Exception {
        Fleet requester = partner("requester@partner.test");
        String depot = depot(requester);
        long approved = proposedRun(requester.company(), depot, "requester@partner.test");
        long rejected = proposedRun(requester.company(), depot, "requester@partner.test");
        // a second manager of the same company decides
        String deciderToken = TestJwts.builder().userId(UUID.randomUUID()).companyId(requester.company())
                .roles("FLEET_MANAGER").capabilities("CARRY", "SELL").email("boss@partner.test").bearer();
        Fleet decider = new Fleet(requester.company(), "boss@partner.test", deciderToken, requester.tag());

        JsonNode approve = ok(call(decider, HttpMethod.POST, "/planning/runs/" + approved + "/approve", null));
        assertThat(approve.get("runId").asText()).isEqualTo(String.valueOf(approved));
        JsonNode reject = ok(call(decider, HttpMethod.POST, "/planning/runs/" + rejected + "/reject",
                "{\"reason\":\"OTHER\",\"comment\":\"za drogo\"}"));
        assertThat(reject.get("decidedByEmail").asText()).isEqualTo("boss@partner.test");
        assertThat(reject.get("requestedByEmail").asText()).isEqualTo("requester@partner.test");

        assertThat(jdbc.queryForObject("SELECT decided_by_email FROM planning_runs WHERE id = ?", String.class, approved))
                .isEqualTo("boss@partner.test");
        JsonNode runs = ok(call(requester, HttpMethod.GET, "/planning/runs", null));
        for (JsonNode run : runs) {
            assertThat(run.get("requestedByEmail").asText()).isEqualTo("requester@partner.test");
            assertThat(run.get("decidedByEmail").asText()).isEqualTo("boss@partner.test");
        }

        JsonNode rows = history(requester, "?entityType=RUN&actor=BOSS@partner.test");
        assertThat(actions(rows)).containsExactlyInAnyOrder("RUN_APPROVED", "RUN_REJECTED");
        JsonNode approvedRow = byAction(rows, "RUN_APPROVED");
        assertThat(approvedRow.get("entityId").asText()).isEqualTo(String.valueOf(approved));
        assertThat(approvedRow.get("before").toString()).isEqualTo("{\"status\":\"PROPOSED\"}");
        assertThat(approvedRow.get("after").toString()).isEqualTo("{\"status\":\"APPROVED\"}");
        JsonNode rejectedRow = byAction(rows, "RUN_REJECTED");
        assertThat(rejectedRow.get("after").toString()).isEqualTo(
                "{\"status\":\"REJECTED\",\"rejectReason\":\"OTHER\",\"rejectComment\":\"za drogo\"}");
        assertThat(history(requester, "?actor=requester@partner.test&entityType=RUN")).isEmpty();
    }

    @Test
    @DisplayName("tripAssignAndReassign")
    void tripAssignAndReassign() throws Exception {
        Fleet f = partner("transport@megatrade.pl");
        String depot = depot(f);
        String first = "KR " + f.tag().substring(0, 4);
        String second = "KR " + f.tag().substring(0, 3) + "Z";
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(first, depot)));
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(second, depot)));
        driver(f.company(), "Anna Nowak", depot);
        driver(f.company(), "Jan Kowal", depot);
        String number = "TW-" + f.tag();
        trip(f.company(), number, first, depot);

        ok(call(f, HttpMethod.POST, "/trips/" + number + "/assignment", "{\"plate\":\"" + second + "\",\"driver\":\"Anna Nowak\"}"));
        ok(call(f, HttpMethod.POST, "/trips/" + number + "/assignment", "{\"plate\":\"" + second + "\",\"driver\":\"Anna Nowak\"}"));
        ok(call(f, HttpMethod.POST, "/trips/" + number + "/assignment", "{\"plate\":\"" + first + "\",\"driver\":\"Jan Kowal\"}"));
        ok(call(f, HttpMethod.POST, "/trips/" + number + "/cancel", null));

        JsonNode rows = history(f, "?entityType=TRIP&entityId=" + number);
        assertThat(actions(rows)).containsExactly("TRIP_CANCELLED", "TRIP_REASSIGNED", "TRIP_ASSIGNED");
        JsonNode assigned = rows.get(2);
        assertThat(assigned.get("entityLabel").asText()).isEqualTo(number);
        assertThat(assigned.get("actorEmail").asText()).isEqualTo("transport@megatrade.pl");
        assertThat(assigned.get("before").toString()).isEqualTo("{\"plate\":\"" + first + "\",\"driver\":null}");
        assertThat(assigned.get("after").toString()).isEqualTo("{\"plate\":\"" + second + "\",\"driver\":\"Anna Nowak\"}");
        JsonNode reassigned = rows.get(1);
        assertThat(reassigned.get("before").toString()).isEqualTo("{\"plate\":\"" + second + "\",\"driver\":\"Anna Nowak\"}");
        assertThat(reassigned.get("after").toString()).isEqualTo("{\"plate\":\"" + first + "\",\"driver\":\"Jan Kowal\"}");
        assertThat(rows.get(0).get("before").toString()).isEqualTo("{\"status\":\"APPROVED\"}");
        assertThat(rows.get(0).get("after").toString()).isEqualTo("{\"status\":\"CANCELLED\"}");
    }

    @Test
    @DisplayName("auditIsScopedByCarrier")
    void auditIsScopedByCarrier() throws Exception {
        Fleet partner = partner("flm@partner.test");
        Fleet platform = platform("planner@nexlify.test");
        String partnerDepot = depot(partner);
        String platformDepot = depot(platform);
        String partnerPlate = "KR " + partner.tag().substring(0, 4);
        String platformPlate = "WA " + platform.tag().substring(0, 4);
        ok(call(partner, HttpMethod.POST, "/vehicles", vehicleBody(partnerPlate, partnerDepot)));
        ok(call(platform, HttpMethod.POST, "/vehicles", vehicleBody(platformPlate, platformDepot)));

        String mine = history(partner, "").toString();
        assertThat(mine).contains(partnerPlate).contains(partnerDepot)
                .doesNotContain(platformPlate).doesNotContain(platformDepot)
                .doesNotContain("planner@nexlify.test");
        String platformRows = history(platform, "?limit=200").toString();
        assertThat(platformRows).contains(platformPlate).contains(platformDepot)
                .doesNotContain(partnerPlate).doesNotContain(partnerDepot)
                .doesNotContain("flm@partner.test");

        // another carrier's entity id is an empty list, exactly like an id nobody has
        assertThat(history(partner, "?entityId=" + VehicleEn.slugOf(platformPlate))).isEmpty();
        assertThat(history(platform, "?entityId=" + VehicleEn.slugOf(partnerPlate))).isEmpty();
        assertThat(history(partner, "?entityType=VEHICLE&entityId=" + VehicleEn.slugOf(platformPlate)).toString())
                .isEqualTo(history(partner, "?entityType=VEHICLE&entityId=no-such-vehicle").toString());
        assertThat(history(partner, "?actor=planner@nexlify.test")).isEmpty();
    }

    @Test
    @DisplayName("failedChangeWritesNoAuditRow")
    void failedChangeWritesNoAuditRow() throws Exception {
        Fleet f = partner("flm@partner.test");
        String depot = depot(f);
        String plate = "KR " + f.tag().substring(0, 4);
        ok(call(f, HttpMethod.POST, "/vehicles", vehicleBody(plate, depot)));
        Answer taken = call(f, HttpMethod.POST, "/vehicles", vehicleBody(plate, depot));
        assertThat(taken.status()).isEqualTo(409);
        assertThat(taken.body().get("code").asText()).isEqualTo("PLATE_TAKEN");
        Answer unknownDepot = call(f, HttpMethod.POST, "/vehicles", vehicleBody("KR " + f.tag().substring(0, 3) + "Q", "NOPE"));
        assertThat(unknownDepot.status()).isEqualTo(422);

        assertThat(history(f, "?entityType=VEHICLE")).hasSize(1);
    }

    @Test
    @DisplayName("auditRowCommitsOrRollsBackWithTheChange")
    void auditRowCommitsOrRollsBackWithTheChange() {
        UUID carrier = UUID.randomUUID();
        CarrierScope scope = new CarrierScope(carrier, CarrierKind.PARTNER, UUID.randomUUID(), "x@partner.test");
        assertThatThrownBy(() -> tx.executeWithoutResult(st -> {
            audit.record(scope, "DEPOT_SAVED", "DEPOT", "KRK", "KRK", null, java.util.Map.of("name", "KRK"));
            throw new IllegalStateException("the change failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(count(carrier)).isZero();

        tx.executeWithoutResult(st -> audit.record(scope, "DEPOT_SAVED", "DEPOT", "KRK", "KRK", null,
                java.util.Map.of("name", "KRK")));
        assertThat(count(carrier)).isEqualTo(1);

        // outside a transaction there is no change to join
        assertThatThrownBy(() -> audit.record(scope, "DEPOT_SAVED", "DEPOT", "KRK", "KRK", null, java.util.Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> audit.recordSystem(carrier, "DRIVER_LINKED", "DRIVER", "d", "d", java.util.Map.of()))
                .isInstanceOf(IllegalTransactionStateException.class);

        tx.executeWithoutResult(st -> audit.recordSystem(carrier, "DRIVER_LINKED", "DRIVER", "drv-1", "Anna",
                java.util.Map.of("email", "anna@partner.test")));
        assertThat(jdbc.queryForObject("SELECT actor_email FROM fleet_audit WHERE carrier_company_id = ? AND action = 'DRIVER_LINKED'",
                String.class, carrier)).isEqualTo("system");
    }

    @Test
    @DisplayName("filtersAndLimit")
    void filtersAndLimit() throws Exception {
        Fleet f = partner("flm@partner.test");
        ZoneId warsaw = ZoneId.of("Europe/Warsaw");
        insertRow(f.company(), "anna@partner.test", "VEHICLE_CREATED", "VEHICLE", "kr-1", LocalDate.of(2026, 3, 10).atTime(23, 30).atZone(warsaw));
        insertRow(f.company(), "Jan@partner.test", "DEPOT_SAVED", "DEPOT", "KRK", LocalDate.of(2026, 3, 11).atTime(0, 30).atZone(warsaw));
        insertRow(f.company(), "anna@partner.test", "TRIP_ASSIGNED", "TRIP", "TW-1", LocalDate.of(2026, 3, 12).atTime(12, 0).atZone(warsaw));

        JsonNode all = history(f, "");
        assertThat(actions(all)).containsExactly("TRIP_ASSIGNED", "DEPOT_SAVED", "VEHICLE_CREATED");
        assertThat(all.get(2).get("at").asText()).isEqualTo("2026-03-10T23:30+01:00");
        assertThat(actions(history(f, "?actor=ANNA@partner.test"))).containsExactly("TRIP_ASSIGNED", "VEHICLE_CREATED");
        assertThat(actions(history(f, "?entityType=DEPOT"))).containsExactly("DEPOT_SAVED");
        assertThat(actions(history(f, "?entityType=TRIP&entityId=TW-1"))).containsExactly("TRIP_ASSIGNED");
        assertThat(history(f, "?entityType=TRIP&entityId=TW-2")).isEmpty();
        // the period is in Warsaw days, both ends included
        assertThat(actions(history(f, "?from=2026-03-11&to=2026-03-11"))).containsExactly("DEPOT_SAVED");
        assertThat(actions(history(f, "?from=2026-03-11"))).containsExactly("TRIP_ASSIGNED", "DEPOT_SAVED");
        assertThat(actions(history(f, "?to=2026-03-10"))).containsExactly("VEHICLE_CREATED");
        assertThat(actions(history(f, "?from=2026-03-10&to=2026-03-12&actor=jan@partner.test&entityType=DEPOT")))
                .containsExactly("DEPOT_SAVED");
        assertThat(history(f, "?from=2026-04-01")).isEmpty();

        jdbc.update("""
                INSERT INTO fleet_audit (id, carrier_company_id, at, actor_email, action, entity_type, entity_id)
                SELECT gen_random_uuid(), ?, now() - (g || ' seconds')::interval, 'bulk@partner.test', 'VEHICLE_UPDATED',
                       'VEHICLE', 'kr-' || g FROM generate_series(1, 205) g""", f.company());
        assertThat(history(f, "")).hasSize(50);
        assertThat(history(f, "?limit=1000")).hasSize(200);
        assertThat(history(f, "?limit=1")).hasSize(1);
        assertThat(history(f, "?limit=0")).hasSize(1);
        assertThat(history(f, "?limit=-5")).hasSize(1);
        assertThat(history(f, "?limit=7")).hasSize(7);
        assertThat(history(f, "?limit=7&actor=bulk@partner.test").get(0).get("entityId").asText()).isEqualTo("kr-1");
    }

    @Test
    @DisplayName("badDateIs400")
    void badDateIs400() throws Exception {
        Fleet f = partner("flm@partner.test");
        for (String query : List.of("?from=2026-13-40", "?to=yesterday", "?from=10.03.2026", "?limit=many",
                "?entityType=SPACESHIP")) {
            Answer a = call(f, HttpMethod.GET, "/audit" + query, null);
            assertThat(a.status()).as(query).isEqualTo(400);
            assertThat(a.body().get("code").asText()).as(query).isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    @DisplayName("onlyFleetRolesReadTheHistory")
    void onlyFleetRolesReadTheHistory() throws Exception {
        String buyer = TestJwts.bearer(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "PURCHASER", "BUY");
        assertThat(mvc.perform(MockMvcRequestBuilders.get(L + "/audit").header("Authorization", buyer)).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(mvc.perform(MockMvcRequestBuilders.get(L + "/audit")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private static List<String> fieldNames(JsonNode node) {
        return node.propertyNames().stream().toList();
    }

    private static List<String> actions(JsonNode rows) {
        return rows.valueStream().map(r -> r.get("action").asText()).toList();
    }

    private static JsonNode byAction(JsonNode rows, String action) {
        return rows.valueStream().filter(r -> r.get("action").asText().equals(action)).findFirst().orElseThrow();
    }

    private int count(UUID carrier) {
        return jdbc.queryForObject("SELECT count(*) FROM fleet_audit WHERE carrier_company_id = ?", Integer.class, carrier);
    }

    private void insertRow(UUID carrier, String actor, String action, String type, String entityId,
                           java.time.ZonedDateTime at) {
        jdbc.update("""
                INSERT INTO fleet_audit (id, carrier_company_id, at, actor_email, action, entity_type, entity_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)""", UUID.randomUUID(), carrier, Timestamp.from(at.toInstant()), actor,
                action, type, entityId);
    }

    private long proposedRun(UUID carrier, String depot, String requestedBy) {
        Long run = jdbc.queryForObject("SELECT nextval('planning_run_seq')", Long.class);
        jdbc.update("INSERT INTO planning_runs (id, carrier_company_id, delivery_date, status, trigger_kind, params, "
                + "requested_by_email) VALUES (?, ?, ?, 'PROPOSED', 'MANUAL', ?, ?)", run, carrier,
                LocalDate.now().plusDays(90), "{\"timeLimitS\":5,\"depot\":\"" + depot
                        + "\",\"vehicleTypes\":[\"VAN\"],\"includeBackhauls\":true}", requestedBy);
        return run;
    }

    private void driver(UUID carrier, String name, String depot) {
        DriverEn d = new DriverEn();
        d.setId(UUID.randomUUID());
        d.setCarrierCompanyId(carrier);
        d.setSlug("drv-" + suffix().toLowerCase());
        d.setName(name);
        d.setPhone("600000000");
        d.setEmail(d.getSlug() + "@nexlify.test");
        d.setDepotCode(depot);
        d.setStatus(DriverStatus.ACTIVE);
        drivers.saveAndFlush(d);
    }

    private void trip(UUID carrier, String number, String plate, String depot) {
        VehicleEn v = vehicles.findByCarrierCompanyIdAndPlate(carrier, plate).orElseThrow();
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setCarrierCompanyId(carrier);
        t.setTripDate(LocalDate.now().plusDays(30));
        t.setStatus(TripStatus.APPROVED);
        t.setVehicleId(v.getId());
        t.setPlate(v.getPlate());
        t.setVehicleTypeCode(VAN);
        t.setVehicleDescription("Bus");
        t.setDepotCode(depot);
        trips.saveAndFlush(t);
    }

    private void shipment(UUID carrier, String number, LocalDate day) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setKind(ShipmentKind.ORDER);
        s.setOrderId(UUID.randomUUID());
        s.setWarehouseId(UUID.randomUUID());
        s.setSellerCompanyId(carrier);
        s.setBuyerCompanyId(UUID.randomUUID());
        s.setCarrierCompanyId(carrier);
        s.setSenderName("Nadawca");
        s.setReceiverName("Odbiorca");
        s.setDropoffCity("Stargard");
        s.setPickupLat(53.43);
        s.setPickupLng(14.55);
        s.setDropoffLat(53.33);
        s.setDropoffLng(15.03);
        s.setWindowFrom(TimeSupport.at(day, "07:00"));
        s.setWindowTo(TimeSupport.at(day, "17:00"));
        s.setPoolDate(day);
        s.setHuCount(1);
        s.setWeightKg(200);
        s.setFloorUnits(10);
        s.setLdm(0.4);
        s.setVolumeM3(1);
        s.setMaxHuLengthMm(1200);
        s.setMaxHuHeightMm(1000);
        s.setStatus(ShipmentStatus.READY_FOR_PLANNING);
        shipments.saveAndFlush(s);
    }
}
