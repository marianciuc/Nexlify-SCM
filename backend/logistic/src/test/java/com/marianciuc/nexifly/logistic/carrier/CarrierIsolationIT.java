package com.marianciuc.nexifly.logistic.carrier;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.IsolationCases.Case;
import com.marianciuc.nexifly.logistic.carrier.IsolationCases.Row;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.pod.PodPhotoStore;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two-way isolation of the platform fleet and a partner fleet (WS-6 §5.1–5.3, 5.15, 15): both own the same set of
 * objects, every endpoint of {@link IsolationCases} is called by each side. Real security chain, real PostgreSQL.
 */
@AutoConfigureMockMvc
// Isolation is not about the 2-minute partner run interval (PartnerPlanningLimitsIT): a fixture run must not block a start.
@org.springframework.test.context.TestPropertySource(properties = "logistics.partner.min-run-interval=PT0S")
class CarrierIsolationIT extends LogisticIntegrationTestBase {

    private static final AtomicInteger DAY = new AtomicInteger();
    private static final String TRACKING = "/api/v1/logistics/shipments/{order}/tracking";

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    RequestMappingHandlerMapping requestMappingHandlerMapping;
    @Autowired
    DepotRepository depots;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    DriverRepository drivers;
    @Autowired
    TripRepository trips;
    @Autowired
    TripStopRepository stops;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    TransportDocumentRepository documents;
    @Autowired
    PodPhotoStore photos;
    @Autowired
    PlanningRunService planning;
    @Autowired
    Json json;

    Side platform;
    Side partner;
    /** Same day of both pools; own per test so that runs never meet rows of another test. */
    LocalDate date;

    /** One carrier with its fixture: {@code keys} fill the placeholders of a template, {@code tag} marks every name. */
    record Side(UUID company, String tag, String token, Map<String, String> keys, UUID driverUser, UUID buyer,
                List<UUID> vehicleIds) {
        Set<String> traces() {
            Set<String> all = new TreeSet<>(Set.of(tag));
            for (String k : List.of("tripId", "shipment", "poolShipment", "stop", "photo")) {
                all.add(keys.get(k));
            }
            all.add("\"id\":\"" + keys.get("run") + "\"");
            return all;
        }
    }

    @BeforeEach
    void world() {
        date = LocalDate.now().plusDays(40 + 7L * DAY.getAndIncrement());
        while (date.getDayOfWeek() != DayOfWeek.TUESDAY) {
            date = date.plusDays(1);
        }
        platform = platformSide();
        partner = partnerSide();
    }

    private Side platformSide() {
        return side(CARRIER, "LOGISTICS_PLANNER", "CARRY,PLATFORM", UUID.randomUUID());
    }

    private Side partnerSide() {
        UUID company = UUID.randomUUID();
        entitlements.apply(new EntitlementsPayload(company, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        return side(company, "FLEET_MANAGER", "CARRY,SELL", company);
    }

    @AfterEach
    void dropPlatformSettings() {
        jdbc.update("DELETE FROM planning_params WHERE carrier_company_id = ?", CARRIER);
        jdbc.update("DELETE FROM crew_rates WHERE carrier_company_id = ?", CARRIER);
        // Runs still open would block "start" of another test on the same date; rows of other tests are not touched.
        jdbc.update("UPDATE planning_runs SET status = 'REJECTED' WHERE delivery_date = ? AND status = 'PROPOSED'", date);
    }

    // ------------------------------------------------------------------------------------------- classification

    @Test
    @DisplayName("everyMappingIsClassified")
    void everyMappingIsClassified() {
        Set<String> mapped = new TreeSet<>();
        requestMappingHandlerMapping.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getName().startsWith("com.marianciuc.nexifly")) {
                return;     // actuator, /error, springdoc
            }
            for (String path : info.getPatternValues()) {
                if (info.getMethodsCondition().getMethods().isEmpty()) {
                    mapped.add("ANY " + path);      // never listed: a mapping has to name its method
                }
                info.getMethodsCondition().getMethods().forEach(m -> mapped.add(m + " " + path));
            }
        });
        assertThat(mapped).hasSizeGreaterThan(50);
        assertThat(IsolationCases.all().keySet()).as("state the isolation rule of every mapping in IsolationCases")
                .containsExactlyInAnyOrderElementsOf(mapped);
    }

    // ------------------------------------------------------------------------------------------- lists

    @Test
    @DisplayName("listsNeverContainForeignRows")
    void listsNeverContainForeignRows() throws Exception {
        SoftAssertions soft = new SoftAssertions();
        for (Side[] pair : bothWays()) {
            Side me = pair[0];
            Side other = pair[1];
            for (Row row : rows(Case.OWN_LIST).values()) {
                Answer a = call(me, HttpMethod.GET, fill(row.path(), me, me), null);
                soft.assertThat(a.status()).as(row.path()).isEqualTo(200);
                for (String trace : other.traces()) {
                    soft.assertThat(a.body()).as("%s of %s", row.path(), me.company()).doesNotContain(trace);
                }
            }
            for (String path : List.of("/vehicles", "/drivers", "/depots", "/documents", "/trips", "/pool",
                    "/vehicles/live", "/planning/pool?date=" + date, "/planning/fleet?date=" + date)) {
                soft.assertThat(call(me, HttpMethod.GET, "/api/v1/logistics" + path, null).body())
                        .as("%s lists the own rows of %s", path, me.company()).contains(me.tag());
            }
            soft.assertThat(call(me, HttpMethod.GET, "/api/v1/logistics/planning/runs", null).body())
                    .contains("\"id\":\"" + me.keys().get("run") + "\"");
        }
        soft.assertAll();
    }

    // ------------------------------------------------------------------------------------------- objects

    @Test
    @DisplayName("foreignAndRandomKeysGiveIdenticalBodies")
    void foreignAndRandomKeysGiveIdenticalBodies() throws Exception {
        Map<String, String> missing = new HashMap<>(Map.of("vehicle", "zz-none", "spareVehicle", "zz-none", "driver", "zz-none", "depot", "NONE", "trip", "TR-NONE",
                "draft", "TR-NONE", "run", "99999999", "shipment", UUID.randomUUID().toString(),
                "order", UUID.randomUUID().toString()));
        SoftAssertions soft = new SoftAssertions();
        for (Side[] pair : bothWays()) {
            Side me = pair[0];
            Side other = pair[1];
            Side nobody = new Side(null, "", "", missing, null, null, List.of());
            Map<String, Row> objects = rows(Case.OWN_OBJECT);
            assertThat(objects).hasSizeGreaterThanOrEqualTo(12);
            for (Map.Entry<String, Row> e : objects.entrySet()) {
                HttpMethod method = method(e.getKey());
                Row row = e.getValue();
                Answer foreign = call(me, method, fill(row.path(), other, me), fill(row.body(), other, me));
                Answer none = call(me, method, fill(row.path(), nobody, me), fill(row.body(), nobody, me));
                // The documents of an unknown trip are an empty list (frontend contract), everything else is 404.
                int expected = e.getKey().endsWith("/documents") ? 200 : 404;
                soft.assertThat(foreign.status()).as("%s by %s", e.getKey(), me.company()).isEqualTo(expected);
                soft.assertThat(none.status()).as(e.getKey()).isEqualTo(expected);
                soft.assertThat(foreign.normalized()).as(e.getKey()).isEqualTo(none.normalized());
            }
        }
        // The platform's at-risk actions on a partner's shipment.
        String path = "/api/v1/logistics/shipments/%s/at-risk-actions";
        Answer foreign = call(platform, HttpMethod.POST, path.formatted(partner.keys().get("shipment")), "{\"action\":\"NOTIFY\"}");
        Answer none = call(platform, HttpMethod.POST, path.formatted(UUID.randomUUID()), "{\"action\":\"NOTIFY\"}");
        Answer notUuid = call(platform, HttpMethod.POST, path.formatted("abc"), "{\"action\":\"NOTIFY\"}");
        soft.assertThat(foreign.status()).isEqualTo(404);
        soft.assertThat(foreign.normalized()).isEqualTo(none.normalized()).isEqualTo(notUuid.normalized());
        soft.assertAll();
    }

    /** Positive control of the two tests around it: without it an endpoint that always answers 404 would pass them. */
    @Test
    @DisplayName("ownKeysSucceed")
    void ownKeysSucceed() throws Exception {
        SoftAssertions soft = new SoftAssertions();
        for (Map.Entry<String, Row> e : rows(Case.OWN_OBJECT).entrySet()) {
            // A fresh fixture per case: the writes consume it.
            for (Side me : List.of(platformSide(), partnerSide())) {
                Answer a = call(me, method(e.getKey()), fill(e.getValue().path(), me, me), fill(e.getValue().body(), me, me));
                soft.assertThat(a.status()).as("%s by %s: %s", e.getKey(), me.company(), a.body()).isEqualTo(200);
                soft.assertThat(a.body()).as(e.getKey()).isNotEqualTo("[]");
            }
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("writesToForeignObjectsAre404AndChangeNothing")
    void writesToForeignObjectsAre404AndChangeNothing() throws Exception {
        String before = snapshot(CARRIER) + snapshot(partner.company());
        int writes = 0;
        for (Side[] pair : bothWays()) {
            for (Map.Entry<String, Row> e : rows(Case.OWN_OBJECT).entrySet()) {
                if (method(e.getKey()) == HttpMethod.GET) {
                    continue;
                }
                writes++;
                Answer a = call(pair[0], method(e.getKey()), fill(e.getValue().path(), pair[1], pair[0]),
                        fill(e.getValue().body(), pair[1], pair[0]));
                assertThat(a.status()).as(e.getKey()).isEqualTo(404);
            }
        }
        // An own run with a foreign trip in it, and a foreign driver on an own trip.
        for (Side[] pair : bothWays()) {
            assertThat(call(pair[0], HttpMethod.POST, "/api/v1/logistics/planning/runs/" + pair[0].keys().get("run") + "/trips/"
                    + pair[1].keys().get("draft") + "/reorder", "{\"index\":0,\"direction\":\"down\"}").status()).isEqualTo(404);
            assertThat(call(pair[0], HttpMethod.POST, fill("/api/v1/logistics/trips/{trip}/assignment", pair[0], pair[0]),
                    "{\"plate\":\"" + pair[0].keys().get("sparePlate") + "\",\"driver\":\"drv-" + pair[1].tag().toLowerCase() + "\"}")
                    .status()).isEqualTo(404);
            assertThat(call(pair[0], HttpMethod.POST, fill("/api/v1/logistics/trips/{trip}/assignment", pair[0], pair[0]),
                    "{\"plate\":\"" + pair[1].keys().get("ownPlate") + "\"}").status()).isEqualTo(404);
        }
        assertThat(writes).isGreaterThanOrEqualTo(16);
        assertThat(snapshot(CARRIER) + snapshot(partner.company())).isEqualTo(before);
    }

    @Test
    @DisplayName("writesWithoutAKeyTouchOnlyOwnRows")
    void writesWithoutAKeyTouchOnlyOwnRows() throws Exception {
        String before = snapshot(CARRIER);
        for (Map.Entry<String, Row> e : rows(Case.OWN_WRITE).entrySet()) {
            Answer a = call(partner, method(e.getKey()), e.getValue().path(), fill(e.getValue().body(), partner, partner));
            assertThat(a.status()).as("%s %s", e.getKey(), a.body()).isBetween(200, 201);
        }
        awaitRun(partner, jdbc.queryForObject("SELECT max(id) FROM planning_runs WHERE carrier_company_id = ?", Long.class,
                partner.company()));
        assertThat(snapshot(CARRIER)).isEqualTo(before);
    }

    // ------------------------------------------------------------------------------------------- platform only

    @Test
    @DisplayName("platformOnlyEndpointsAre403ForPartner")
    void platformOnlyEndpointsAre403ForPartner() throws Exception {
        SoftAssertions soft = new SoftAssertions();
        Map<String, Row> only = rows(Case.PLATFORM_ONLY);
        assertThat(only).hasSizeGreaterThanOrEqualTo(8);
        for (String roles : List.of("FLEET_MANAGER", "COMPANY_ADMIN")) {
            Side caller = with(partner, roles, "CARRY,SELL");
            for (Map.Entry<String, Row> e : only.entrySet()) {
                Answer a = call(caller, method(e.getKey()), fill(e.getValue().path(), partner, partner),
                        fill(e.getValue().body(), partner, partner));
                soft.assertThat(a.status()).as("%s %s", roles, e.getKey()).isEqualTo(403);
                soft.assertThat(a.body()).as(e.getKey()).contains("FLEET_ACCESS_DENIED");
            }
        }
        soft.assertThat(call(platform, HttpMethod.GET, "/api/v1/logistics/dock-board", null).status()).isEqualTo(200);
        soft.assertThat(call(platform, HttpMethod.GET, "/api/v1/logistics/pool/transfers", null).status()).isEqualTo(200);
        soft.assertAll();
    }

    @Test
    @DisplayName("partnerOnlyEndpointsAre403ForPlatform")
    void partnerOnlyEndpointsAre403ForPlatform() throws Exception {
        SoftAssertions soft = new SoftAssertions();
        Map<String, Row> only = rows(Case.PARTNER_ONLY);
        assertThat(only).hasSize(2);
        for (Map.Entry<String, Row> e : only.entrySet()) {
            Answer denied = call(platform, method(e.getKey()), e.getValue().path(), e.getValue().body());
            soft.assertThat(denied.status()).as(e.getKey()).isEqualTo(403);
            soft.assertThat(denied.body()).as(e.getKey()).contains("FLEET_ACCESS_DENIED");
            soft.assertThat(call(partner, method(e.getKey()), e.getValue().path(), e.getValue().body()).status())
                    .as("%s by a partner", e.getKey()).isEqualTo(200);
        }
        soft.assertAll();
    }

    @Test
    @DisplayName("platformRolesOfAnotherCompanyAreDenied")
    void platformRolesOfAnotherCompanyAreDenied() throws Exception {
        Side fake = with(partner, "LOGISTICS_PLANNER", "CARRY");
        for (String path : List.of("/api/v1/logistics/vehicles", "/api/v1/dock-slots/today")) {
            Answer a = call(fake, HttpMethod.GET, path, null);
            assertThat(a.status()).as(path).isEqualTo(403);
            assertThat(a.body()).contains("FLEET_ACCESS_DENIED");
        }
        // The seller's own loading day stays available to its warehouse staff.
        assertThat(call(with(partner, "WAREHOUSE_OPERATOR", "SELL"), HttpMethod.GET, "/api/v1/dock-slots/today", null)
                .status()).isEqualTo(200);
    }

    @Test
    @DisplayName("partnerReportHasNoPlatformSavings")
    void partnerReportHasNoPlatformSavings() throws Exception {
        jdbc.update("UPDATE planning_runs SET status = 'APPROVED', matrix_source = 'GRAPHHOPPER', solo_cost = 777, "
                + "plan_cost = 500 WHERE id = ?", Long.valueOf(partner.keys().get("run")));
        Answer a = call(partner, HttpMethod.GET, fill("/api/v1/logistics/reports?month={month}", partner, partner), null);
        JsonNode report = json.tree(a.body());
        assertThat(report.path("runs").asInt()).isEqualTo(1);
        assertThat(report.path("savings").isNull() || report.path("savings").isMissingNode()).isTrue();
        assertThat(a.body()).doesNotContain("777").doesNotContain("277").contains("500");
    }

    // ------------------------------------------------------------------------------------------- keys per carrier

    @Test
    @DisplayName("foreignPlateIsNotTaken")
    void foreignPlateIsNotTaken() throws Exception {
        String body = "{\"plate\":\"%s\",\"typeCode\":\"VAN_3_5T\",\"depot\":\"%s\"}";
        assertThat(call(partner, HttpMethod.POST, "/api/v1/logistics/vehicles",
                body.formatted(platform.keys().get("ownPlate"), partner.keys().get("depot"))).status()).isEqualTo(200);
        Answer own = call(partner, HttpMethod.POST, "/api/v1/logistics/vehicles",
                body.formatted(partner.keys().get("ownPlate"), partner.keys().get("depot")));
        assertThat(own.status()).isEqualTo(409);
        assertThat(own.body()).contains("PLATE_TAKEN");
        // A depot of the platform is unknown to the partner.
        Answer depot = call(partner, HttpMethod.POST, "/api/v1/logistics/vehicles",
                body.formatted("ZZ 12345", platform.keys().get("depot")));
        assertThat(depot.status()).isEqualTo(422);
        assertThat(depot.body()).contains("DEPOT_UNKNOWN");
    }

    @Test
    @DisplayName("foreignDepotInPlanningParamsIs422")
    void foreignDepotInPlanningParamsIs422() throws Exception {
        String body = "{\"timeLimitS\":5,\"depot\":\"%s\",\"vehicleTypes\":[\"VAN\"],\"includeBackhauls\":true}";
        Answer foreign = call(partner, HttpMethod.PUT, "/api/v1/logistics/planning/params",
                body.formatted(platform.keys().get("depot")));
        assertThat(foreign.status()).isEqualTo(422);
        assertThat(foreign.body()).contains("DEPOT_UNKNOWN");
        Answer mixed = call(partner, HttpMethod.PUT, "/api/v1/logistics/planning/params",
                body.formatted(partner.keys().get("depot") + "+" + platform.keys().get("depot")));
        assertThat(mixed.status()).isEqualTo(422);
        assertThat(call(partner, HttpMethod.PUT, "/api/v1/logistics/planning/params",
                body.formatted(partner.keys().get("depot"))).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("foreignEmailIsNotTaken")
    void foreignEmailIsNotTaken() throws Exception {
        String body = "{\"name\":\"Jan\",\"phone\":\"600\",\"email\":\"drv-%s@nexlify.test\"}";
        assertThat(call(platform, HttpMethod.POST, "/api/v1/logistics/drivers/invitations",
                body.formatted(partner.tag().toLowerCase())).status()).isEqualTo(200);
        Answer own = call(platform, HttpMethod.POST, "/api/v1/logistics/drivers/invitations",
                body.formatted(platform.tag().toLowerCase()));
        assertThat(own.status()).isEqualTo(409);
        assertThat(own.body()).contains("EMAIL_TAKEN");
    }

    @Test
    @DisplayName("sameTripNumberReturnsOwn")
    void sameTripNumberReturnsOwn() throws Exception {
        String number = "SAME-" + platform.tag();
        jdbc.update("UPDATE trips SET number = ? WHERE id IN (?, ?)", number,
                UUID.fromString(platform.keys().get("tripId")), UUID.fromString(partner.keys().get("tripId")));
        for (Side me : List.of(platform, partner)) {
            assertThat(call(me, HttpMethod.GET, "/api/v1/logistics/trips/" + number, null).body())
                    .contains(me.keys().get("ownPlate"));
            assertThat(call(me, HttpMethod.GET, "/api/v1/logistics/trips/" + number + "/documents", null).body())
                    .contains("CMR-" + me.tag());
        }
    }

    // ------------------------------------------------------------------------------------------- PoD and tracking

    @Test
    @DisplayName("podOfForeignShipmentIs403")
    void podOfForeignShipmentIs403() throws Exception {
        for (Side[] pair : bothWays()) {
            for (Row row : rows(Case.POD_RULES).values()) {
                Answer foreign = call(pair[0], HttpMethod.GET, fill(row.path(), pair[1], pair[1]), null);
                assertThat(foreign.status()).as(row.path()).isEqualTo(403);
                assertThat(foreign.body()).contains("POD_ACCESS_DENIED");
                assertThat(call(pair[0], HttpMethod.GET, fill(row.path(), pair[0], pair[0]), null).status())
                        .as(row.path()).isEqualTo(200);
            }
        }
        Side buyer = new Side(partner.buyer(), "", token(UUID.randomUUID(), partner.buyer(), "PURCHASER", "BUY"),
                Map.of(), null, null, List.of());
        assertThat(call(buyer, HttpMethod.GET, fill("/api/v1/logistics/stops/{stop}/pod/photos", partner, partner), null)
                .status()).isEqualTo(200);
        assertThat(call(buyer, HttpMethod.GET, fill("/api/v1/logistics/stops/{directStop}/pod/photos", partner, partner),
                null).status()).as("the counterparty of a direct sale").isEqualTo(403);
    }

    @Test
    @DisplayName("moderatorSeesPodOfPartnerOrderButNotDirect")
    void moderatorSeesPodOfPartnerOrderButNotDirect() throws Exception {
        Side moderator = with(platform, "PLATFORM_MODERATOR", "PLATFORM");
        assertThat(call(moderator, HttpMethod.GET, fill("/api/v1/logistics/stops/{stop}/pod/photos", partner, partner), null)
                .status()).isEqualTo(200);
        assertThat(call(moderator, HttpMethod.GET, fill("/api/v1/logistics/orders/{order}/pod/photos", partner, partner), null)
                .status()).isEqualTo(200);
        assertThat(call(moderator, HttpMethod.GET, fill("/api/v1/logistics/stops/{directStop}/pod/photos", partner, partner),
                null).status()).isEqualTo(403);
        assertThat(call(partner, HttpMethod.GET, fill("/api/v1/logistics/stops/{directStop}/pod/photos", partner, partner),
                null).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("trackingOfForeignOrderIs404")
    void trackingOfForeignOrderIs404() throws Exception {
        for (Side[] pair : bothWays()) {
            Answer foreign = call(pair[0], HttpMethod.GET, fill(TRACKING, pair[1], pair[1]), null);
            Answer none = call(pair[0], HttpMethod.GET, "/api/v1/logistics/shipments/" + UUID.randomUUID() + "/tracking", null);
            assertThat(foreign.status()).isEqualTo(404);
            assertThat(foreign.normalized()).isEqualTo(none.normalized());
            assertThat(call(pair[0], HttpMethod.GET, "/api/v1/logistics/shipments?orderId=" + pair[1].keys().get("order"), null)
                    .body()).isEqualTo("[]");
            Answer own = call(pair[0], HttpMethod.GET, fill(TRACKING, pair[0], pair[0]), null);
            assertThat(own.status()).isEqualTo(200);
            assertThat(json.tree(own.body()).path("vehicle").asString()).isEqualTo(pair[0].keys().get("ownPlate"));
        }
        Side buyer = new Side(partner.buyer(), "", token(UUID.randomUUID(), partner.buyer(), "PURCHASER", "BUY"),
                Map.of(), null, null, List.of());
        JsonNode seen = json.tree(call(buyer, HttpMethod.GET, fill(TRACKING, partner, partner), null).body());
        assertThat(seen.path("shipmentNumber").asString()).contains(partner.tag());
        assertThat(seen.path("vehicle").asString()).as("no vehicle of a partner for the buyer").isEmpty();
        assertThat(seen.path("vehiclePosition").path("lat").asDouble()).as("no GPS").isEqualTo(53.43);
        // Readiness of another carrier's shipment.
        Side operator = with(platform, "LOGISTICS_OPERATOR", "CARRY,PLATFORM");
        assertThat(call(operator, HttpMethod.POST, "/api/v1/logistics/orders/" + partner.keys().get("order") + "/ready", null)
                .status()).isEqualTo(404);
        assertThat(call(operator, HttpMethod.POST, "/api/v1/logistics/shipments/" + partner.keys().get("poolShipment") + "/ready",
                null).status()).isEqualTo(404);
    }

    @Test
    @DisplayName("driverSeesOnlyTheOwnCarriersTrips")
    void driverSeesOnlyTheOwnCarriersTrips() throws Exception {
        for (Side[] pair : bothWays()) {
            Side driver = new Side(pair[0].company(), "", token(pair[0].driverUser(), pair[0].company(), driverRole(pair[0]), "CARRY"),
                    Map.of(), null, null, List.of());
            String event = "{\"id\":\"%s\",\"type\":\"TRIP_STARTED\",\"payload\":{}}";
            for (String ref : List.of(pair[1].keys().get("tripId"), pair[1].keys().get("live"), "TR-NONE")) {
                assertThat(call(driver, HttpMethod.POST, "/api/v1/logistics/driver/trips/" + ref + "/events",
                        event.formatted(UUID.randomUUID())).status()).as(ref).isEqualTo(404);
            }
            for (String stop : List.of(pair[1].keys().get("stop"), UUID.randomUUID().toString())) {
                assertThat(mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/logistics/driver/stops/{id}/pod/photos", stop)
                        .file(new MockMultipartFile("file", new byte[]{1})).header("Authorization", driver.token()))
                        .andReturn().getResponse().getStatus()).isEqualTo(404);
            }
            assertThat(call(driver, HttpMethod.GET, fill("/api/v1/logistics/stops/{stop}/pod/photos", pair[1], pair[1]), null)
                    .status()).isEqualTo(403);
            assertThat(call(driver, HttpMethod.GET, fill("/api/v1/logistics/stops/{stop}/pod/photos", pair[0], pair[0]), null)
                    .status()).isEqualTo(200);
            assertThat(call(driver, HttpMethod.GET, "/api/v1/logistics/driver/trip/today", null).status()).isEqualTo(200);
        }
        // The account is tied to a profile of the platform: no profile in the partner's company.
        Side stray = new Side(partner.company(), "", token(platform.driverUser(), partner.company(), "DRIVER", "CARRY"),
                Map.of(), null, null, List.of());
        assertThat(call(stray, HttpMethod.GET, "/api/v1/logistics/driver/trip/today", null).status()).isEqualTo(404);
        // The accounts of one side presented with any role in the company of the other side reach nothing (§5.7).
        for (String role : List.of("DRIVER", "FLEET_DRIVER")) {
            Side partnerAccountOnPlatform = new Side(platform.company(), "",
                    token(partner.driverUser(), platform.company(), role, "CARRY"), Map.of(), null, null, List.of());
            assertThat(call(partnerAccountOnPlatform, HttpMethod.GET, "/api/v1/logistics/driver/trip/today", null).status())
                    .as("partner driver account as %s of the platform", role).isEqualTo(404);
            Side platformAccountOnPartner = new Side(partner.company(), "",
                    token(platform.driverUser(), partner.company(), role, "CARRY"), Map.of(), null, null, List.of());
            assertThat(call(platformAccountOnPartner, HttpMethod.GET, "/api/v1/logistics/driver/trip/today", null).status())
                    .as("platform driver account as %s of the partner", role).isEqualTo(404);
        }
    }

    @Test
    @DisplayName("driverEventsAndPositionsReachOnlyTheOwnTrip")
    void driverEventsAndPositionsReachOnlyTheOwnTrip() throws Exception {
        for (Side s : List.of(platform, partner)) {
            jdbc.update("UPDATE trips SET trip_date = ? WHERE carrier_company_id = ? AND number = ?",
                    LocalDate.now(TimeSupport.ZONE), s.company(), s.keys().get("live"));
        }
        Map<String, Row> driverRows = rows(Case.DRIVER_OWN);
        for (Side[] pair : bothWays()) {
            Side driver = new Side(pair[0].company(), pair[0].tag(), token(pair[0].driverUser(), pair[0].company(), driverRole(pair[0]),
                    "CARRY"), pair[0].keys(), null, null, List.of());
            for (String mapping : List.of("POST /api/v1/logistics/driver/trips/{tripId}/events",
                    "POST /api/v1/logistics/driver/events")) {
                Row row = driverRows.get(mapping);
                assertThat(call(driver, HttpMethod.POST, fill(row.path(), pair[1], driver), fill(row.body(), pair[1], driver))
                        .status()).as(mapping).isEqualTo(404);
                Answer own = call(driver, HttpMethod.POST, fill(row.path(), driver, driver), fill(row.body(), driver, driver));
                assertThat(own.status()).as("%s %s", mapping, own.body()).isEqualTo(200);
                assertThat(own.body()).contains(pair[0].keys().get("live"));
            }
            Answer today = call(driver, HttpMethod.GET, driverRows.get("GET /api/v1/logistics/driver/trip/today").path(), null);
            assertThat(today.status()).isEqualTo(200);
            assertThat(today.body()).contains(pair[0].keys().get("live")).doesNotContain(pair[1].tag());

            jdbc.update("UPDATE vehicles SET last_lat = 52, last_signal_at = NULL WHERE id IN (?, ?)",
                    pair[0].vehicleIds().getFirst(), pair[1].vehicleIds().getFirst());
            Row position = driverRows.get("POST /api/v1/logistics/driver/positions");
            assertThat(call(driver, HttpMethod.POST, position.path(), position.body()).status()).isEqualTo(204);
            assertThat(lat(pair[0])).isEqualTo(50.5);
            assertThat(lat(pair[1])).isEqualTo(52.0);
        }
    }

    private Double lat(Side s) {
        return jdbc.queryForObject("SELECT last_lat FROM vehicles WHERE id = ?", Double.class, s.vehicleIds().getFirst());
    }

    @Test
    @DisplayName("lockedUnitOfAnotherCarrierScansAsUnknown")
    void lockedUnitOfAnotherCarrierScansAsUnknown() throws Exception {
        String sscc = "3590" + String.format("%014d", ThreadLocalRandom.current().nextLong(100_000_000_000_000L));
        jdbc.update("INSERT INTO shipment_handling_units (id, shipment_id, seq, sscc, kind, length_mm, width_mm, height_mm, "
                + "weight_kg, locked) VALUES (?, ?, 1, ?, 'EUR', 1200, 800, 1000, 100, true)", UUID.randomUUID(),
                UUID.fromString(platform.keys().get("shipment")), sscc);
        assertThat(scan(partner, sscc)).isEqualTo("HU_UNKNOWN").isEqualTo(scan(partner, "359099999999999999"));
        assertThat(scan(platform, sscc)).as("on the own trip").isEqualTo("HU_LOCKED");
    }

    private String scan(Side s, String sscc) throws Exception {
        Side driver = new Side(s.company(), "", token(s.driverUser(), s.company(), driverRole(s), "CARRY"), Map.of(), null, null,
                List.of());
        Answer a = call(driver, HttpMethod.POST, "/api/v1/logistics/driver/trips/" + s.keys().get("live") + "/events",
                "{\"id\":\"%s\",\"type\":\"HU_SCANNED\",\"payload\":{\"stopId\":\"%s\",\"sscc\":\"%s\"}}".formatted(
                        UUID.randomUUID(), s.keys().get("stop"), sscc));
        assertThat(a.status()).as(a.body()).isEqualTo(200);
        return json.tree(a.body()).path("scan").path("code").asString();
    }

    // ------------------------------------------------------------------------------------------- order side, docks, public

    @Test
    @DisplayName("orderSideReadsNeedAParty")
    void orderSideReadsNeedAParty() throws Exception {
        for (Side[] pair : bothWays()) {
            for (Map.Entry<String, Row> e : rows(Case.ORDER_PARTY).entrySet()) {
                Side me = method(e.getKey()) == HttpMethod.GET ? pair[0] : with(pair[0],
                        pair[0] == platform ? "LOGISTICS_OPERATOR" : "WAREHOUSE_OPERATOR", "CARRY,SELL");
                Answer foreign = call(me, method(e.getKey()), fill(e.getValue().path(), pair[1], me), null);
                boolean list = e.getKey().equals("GET /api/v1/logistics/shipments");
                assertThat(foreign.status()).as(e.getKey()).isEqualTo(list ? 200 : 404);
                if (list) {
                    assertThat(foreign.body()).isEqualTo("[]");
                }
                Answer own = call(me, method(e.getKey()), fill(e.getValue().path(), me, me), null);
                assertThat(own.status()).as("%s %s", e.getKey(), own.body()).isEqualTo(200);
                assertThat(own.body()).as(e.getKey()).isNotEqualTo("[]");
            }
        }
    }

    @Test
    @DisplayName("dockSlotsOfAnotherWarehouseOwnerAre404")
    void dockSlotsOfAnotherWarehouseOwnerAre404() throws Exception {
        Map<String, Row> slots = rows(Case.WAREHOUSE_OWN);
        Side nobody = new Side(null, "", "", Map.of("slot", UUID.randomUUID().toString()), null, null, List.of());
        for (Side[] pair : bothWays()) {
            Side me = with(pair[0], pair[0] == platform ? "LOGISTICS_OPERATOR" : "WAREHOUSE_OPERATOR", "CARRY,SELL");
            String before = snapshot(pair[1].company());
            for (Map.Entry<String, Row> e : slots.entrySet()) {
                Answer foreign = call(me, method(e.getKey()), fill(e.getValue().path(), pair[1], me),
                        fill(e.getValue().body(), pair[1], me));
                if (method(e.getKey()) == HttpMethod.GET) {
                    assertThat(foreign.status()).isEqualTo(200);
                    assertThat(foreign.body()).doesNotContain(pair[1].keys().get("slot"));
                    continue;
                }
                Answer none = call(me, method(e.getKey()), fill(e.getValue().path(), nobody, me),
                        fill(e.getValue().body(), nobody, me));
                assertThat(foreign.status()).as("%s %s", e.getKey(), foreign.body()).isEqualTo(404);
                assertThat(foreign.normalized()).isEqualTo(none.normalized());
            }
            assertThat(snapshot(pair[1].company())).isEqualTo(before);
        }
        Side owner = with(partner, "WAREHOUSE_OPERATOR", "SELL");
        for (Map.Entry<String, Row> e : slots.entrySet()) {
            Answer own = call(owner, method(e.getKey()), fill(e.getValue().path(), partner, owner),
                    fill(e.getValue().body(), partner, owner));
            assertThat(own.status()).as("%s %s", e.getKey(), own.body()).isNotIn(403, 404, 500);
            if (method(e.getKey()) == HttpMethod.GET) {
                assertThat(own.body()).contains(partner.keys().get("slot"));
            }
        }
    }

    @Test
    @DisplayName("publicEndpointsCarryNothingOfACarrier")
    void publicEndpointsCarryNothingOfACarrier() throws Exception {
        for (Side me : List.of(platform, partner)) {
            for (Map.Entry<String, Row> e : rows(Case.PUBLIC_GEO).entrySet()) {
                Answer a = call(me, method(e.getKey()), e.getValue().path(), e.getValue().body());
                assertThat(a.status()).as("%s %s", e.getKey(), a.body()).isEqualTo(200);
                for (Side s : List.of(platform, partner)) {
                    assertThat(a.body()).as(e.getKey()).doesNotContain("WX " + s.tag()).doesNotContain(s.keys().get("tripId"));
                }
            }
        }
    }

    @Test
    @DisplayName("internalEndpointsRefuseEveryUserToken")
    void internalEndpointsRefuseEveryUserToken() throws Exception {
        assertThat(rows(Case.SYSTEM_INTERNAL)).isNotEmpty();
        for (Side me : List.of(platform, partner, with(platform, "PLATFORM_ADMIN", "PLATFORM"),
                with(partner, "COMPANY_ADMIN", "CARRY"))) {
            for (Map.Entry<String, Row> e : rows(Case.SYSTEM_INTERNAL).entrySet()) {
                Answer a = call(me, method(e.getKey()), e.getValue().path(), e.getValue().body());
                assertThat(a.status()).as("%s %s", e.getKey(), a.body()).isEqualTo(403);
            }
        }
    }

    @Test
    @DisplayName("quoteShowsTheTariffToPlatformStaffOnly")
    void quoteShowsTheTariffToPlatformStaffOnly() throws Exception {
        Row quote = IsolationCases.all().get("POST /api/v1/logistics/quotes");
        for (Side caller : List.of(partner, with(partner, "PURCHASER", "BUY"), with(partner, "LOGISTICS_PLANNER", "CARRY"),
                with(platform, "DRIVER", "CARRY"))) {
            Answer a = call(caller, HttpMethod.POST, quote.path(), quote.body());
            assertThat(a.status()).as(a.body()).isEqualTo(200);
            JsonNode r = json.tree(a.body());
            assertThat(r.path("breakdown").path("totalMin").asInt()).isPositive();
            // read by orders (checkout price) and rfq
            for (String field : List.of("quoteId", "priceNet", "vehicleType", "quoteSource",
                    "earliestDeliveryDate", "km")) {
                assertThat(r.has(field)).as(field).isTrue();
            }
            // the stand-alone cost next to the price would reveal the platform's margin
            for (String field : List.of("soloCostNet", "costSolo", "tariff", "margin", "consolidationDiscount", "dShare",
                    "sHat")) {
                assertThat(a.body()).as("internal cost").doesNotContain("\"" + field + "\"");
            }
        }
        JsonNode full = json.tree(call(platform, HttpMethod.POST, quote.path(), quote.body()).body());
        assertThat(full.path("breakdown").path("tariff").has("dShare")).isTrue();
        assertThat(full.path("breakdown").has("costSolo")).isTrue();
        assertThat(full.has("soloCostNet")).as("platform staff").isTrue();
        // orders ranks warehouses by C_solo and calls as SYSTEM_INTERNAL
        Side system = new Side(platform.company(), platform.tag(), TestJwts.system(), platform.keys(),
                platform.driverUser(), platform.buyer(), platform.vehicleIds());
        JsonNode internal = json.tree(call(system, HttpMethod.POST, quote.path(), quote.body()).body());
        assertThat(internal.has("soloCostNet")).as("SYSTEM_INTERNAL").isTrue();
        assertThat(internal.path("breakdown").has("costSolo")).as("SYSTEM_INTERNAL").isTrue();
        // The stored quote keeps the whole breakdown.
        assertThat(jdbc.queryForObject("SELECT breakdown FROM delivery_quotes ORDER BY created_at DESC LIMIT 1", String.class))
                .contains("costSolo");
    }

    // ------------------------------------------------------------------------------------------- planning

    @Test
    @DisplayName("platformRunIgnoresPartnerFleetAndPool")
    void platformRunIgnoresPartnerFleetAndPool() throws Exception {
        runUsesOnly(platform, partner, "TR-");
    }

    @Test
    @DisplayName("partnerRunIgnoresPlatformFleetAndPool")
    void partnerRunIgnoresPlatformFleetAndPool() throws Exception {
        runUsesOnly(partner, platform, "TW-");
        assertThat(jdbc.queryForList("SELECT DISTINCT number FROM transport_documents WHERE carrier_company_id = ?",
                String.class, partner.company())).allMatch(n -> n.contains(partner.tag()));
        long run = jdbc.queryForObject("SELECT max(id) FROM planning_runs WHERE carrier_company_id = ?", Long.class,
                partner.company());
        Answer approved = call(partner, HttpMethod.POST, "/api/v1/logistics/planning/runs/" + run + "/approve", null);
        assertThat(approved.status()).as(approved.body()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM dock_slots WHERE carrier_company_id = ?", Long.class,
                partner.company())).as("no dock slots for a partner besides the fixture's").isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT d.number FROM transport_documents d JOIN trips t ON t.id = d.trip_id "
                + "WHERE t.run_id = ? AND d.kind = 'CMR'", String.class, run)).isNotEmpty().allMatch(n -> n.endsWith("/0001"));
    }

    private void runUsesOnly(Side me, Side other, String prefix) throws Exception {
        configure(me);
        long run = startRun(me);
        awaitRun(me, run);
        Map<String, Object> row = jdbc.queryForMap("SELECT status, error, shipments_count, carrier_company_id "
                + "FROM planning_runs WHERE id = ?", run);
        assertThat(row.get("status")).as(String.valueOf(row.get("error"))).isEqualTo("PROPOSED");
        assertThat(row.get("shipments_count")).isEqualTo(1);
        List<Map<String, Object>> result = jdbc.queryForList("SELECT number, vehicle_id, driver_id, carrier_company_id "
                + "FROM trips WHERE run_id = ?", run);
        assertThat(result).isNotEmpty().allSatisfy(t -> {
            assertThat(t.get("carrier_company_id")).isEqualTo(me.company());
            assertThat(me.vehicleIds()).contains((UUID) t.get("vehicle_id"));
            assertThat((String) t.get("number")).startsWith(prefix);
            assertThat(t.get("driver_id")).hasToString(me.keys().get("driverId"));
        });
        assertThat(jdbc.queryForList("SELECT s.shipment_ids FROM trip_stops s JOIN trips t ON t.id = s.trip_id "
                + "WHERE t.run_id = ?", String.class, run)).isNotEmpty()
                .allMatch(ids -> ids.contains(me.keys().get("poolShipment")) && !ids.contains(other.keys().get("poolShipment")));
        // The other carrier may plan the same day: its run does not count as "a run exists".
        assertThat(call(other, HttpMethod.POST, "/api/v1/logistics/planning/runs/" + run + "/reject", "{}").status())
                .isEqualTo(404);
    }

    @Test
    @DisplayName("scheduledRunCreatesNoPartnerRun")
    void scheduledRunCreatesNoPartnerRun() throws Exception {
        configure(platform);
        PlanningRunService target = AopTestUtils.getTargetObject(planning);
        LogisticsProperties props = (LogisticsProperties) ReflectionTestUtils.getField(target, "props");
        LogisticsProperties.Planning p = props.planning();
        LogisticsProperties enabled = new LogisticsProperties(props.platformCarrierId(), props.tariff(),
                new LogisticsProperties.Planning(p.runTime(), p.cutOff(), 5, p.maxTimeLimitS(), p.maxIterations(),
                        p.shiftStart(), p.shiftHours(), p.maxShiftHours(), true),
                props.graphhopper(), props.shipments(), props.driver(), props.partner());
        LocalDate next = TimeSupport.nextWorkday(LocalDate.now(TimeSupport.ZONE));
        for (Side s : List.of(platform, partner)) {
            jdbc.update("UPDATE shipments SET pool_date = ? WHERE id = ?", next, UUID.fromString(s.keys().get("poolShipment")));
        }
        jdbc.update("UPDATE planning_runs SET status = 'REJECTED' WHERE delivery_date = ? AND status IN ('QUEUED','PROPOSED')",
                next);
        long last = jdbc.queryForObject("SELECT max(id) FROM planning_runs", Long.class);
        ReflectionTestUtils.setField(target, "props", enabled);
        try {
            // As the scheduler calls it: through the proxy, with no transaction around.
            planning.scheduledRun();
        } finally {
            ReflectionTestUtils.setField(target, "props", props);
        }
        List<Map<String, Object>> created = jdbc.queryForList("SELECT id, carrier_company_id, trigger_kind FROM planning_runs "
                + "WHERE id > ?", last);
        assertThat(created).singleElement().satisfies(r -> {
            assertThat(r.get("carrier_company_id")).isEqualTo(CARRIER);
            assertThat(r.get("trigger_kind")).isEqualTo("SCHEDULED");
        });
        awaitRun(platform, (Long) created.getFirst().get("id"));
        assertThat(jdbc.queryForObject("SELECT status FROM planning_runs WHERE id = ?", String.class,
                created.getFirst().get("id"))).as("the worker ran").isEqualTo("PROPOSED");
        jdbc.update("UPDATE planning_runs SET status = 'REJECTED' WHERE id = ?", created.getFirst().get("id"));
        jdbc.update("DELETE FROM shipments WHERE id = ?", UUID.fromString(platform.keys().get("poolShipment")));
    }

    @Test
    @DisplayName("vehicleRetireExcludesItFromPlanning")
    void vehicleRetireExcludesItFromPlanning() throws Exception {
        Answer busy = call(partner, HttpMethod.POST, fill("/api/v1/logistics/vehicles/{vehicle}/retire", partner, partner), null);
        assertThat(busy.status()).isEqualTo(409);
        assertThat(busy.body()).contains("VEHICLE_ALREADY_ASSIGNED");

        String spare = "/api/v1/logistics/vehicles/" + partner.keys().get("spareVehicle") + "/retire";
        for (int i = 0; i < 2; i++) {
            Answer retired = call(partner, HttpMethod.POST, spare, null);
            assertThat(retired.status()).as(retired.body()).isEqualTo(200);
            assertThat(json.tree(retired.body()).path("status").asString()).isEqualTo("RETIRED");
        }
        assertThat(jdbc.queryForObject("SELECT retired_at IS NOT NULL FROM vehicles WHERE id = ?", Boolean.class,
                partner.vehicleIds().get(1))).isTrue();
        assertThat(call(partner, HttpMethod.GET, fill("/api/v1/logistics/planning/fleet?date={date}", partner, partner), null)
                .body()).contains(partner.keys().get("ownPlate")).doesNotContain(partner.keys().get("sparePlate"));
        assertThat(call(partner, HttpMethod.POST, fill("/api/v1/logistics/trips/{trip}/assignment", partner, partner),
                "{\"plate\":\"" + partner.keys().get("sparePlate") + "\"}").status()).isEqualTo(404);

        configure(partner);
        long run = startRun(partner);
        awaitRun(partner, run);
        assertThat(jdbc.queryForList("SELECT DISTINCT vehicle_id FROM trips WHERE run_id = ?", UUID.class, run))
                .containsExactly(partner.vehicleIds().getFirst());
    }

    // ------------------------------------------------------------------------------------------- calls

    record Answer(int status, String body, JsonNode tree) {
        /** The problem body without its per-request fields. */
        Map<String, Object> normalized() {
            Map<String, Object> fields = new LinkedHashMap<>();
            if (!tree.isObject()) {
                fields.put("body", body);
            } else {
                tree.properties().stream().filter(e -> !Set.of("instance", "traceId", "correlationId").contains(e.getKey()))
                        .forEach(e -> fields.put(e.getKey(), e.getValue().toString()));
            }
            return fields;
        }
    }

    private Answer call(Side caller, HttpMethod method, String uri, String body) throws Exception {
        var request = MockMvcRequestBuilders.request(method, java.net.URI.create(uri))
                .header("Authorization", caller.token());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
        String text = r.getContentAsString(UTF_8);
        boolean isJson = r.getContentType() != null && r.getContentType().contains("json") && !text.isBlank();
        return new Answer(r.getStatus(), text, json.tree(isJson ? text : "[]"));
    }

    private static HttpMethod method(String mapping) {
        return HttpMethod.valueOf(mapping.substring(0, mapping.indexOf(' ')));
    }

    private String fill(String template, Side addressed, Side caller) {
        if (template == null) {
            return null;
        }
        String text = template.replace("{date}", date.toString()).replace("{month}", date.toString().substring(0, 7))
                .replace("{newPlate}", "ZN " + caller.tag()).replace("{newDepot}", "N" + caller.tag())
                .replace("{ownDepot}", caller.keys().get("depot")).replace("{ownPlate}", caller.keys().get("ownPlate"))
                .replace("{ownSpare}", caller.keys().get("sparePlate")).replace("{uuid}", UUID.randomUUID().toString());
        for (Map.Entry<String, String> k : addressed.keys().entrySet()) {
            text = text.replace("{" + k.getKey() + "}", k.getValue());
        }
        return text;
    }

    private static Map<String, Row> rows(Case kind) {
        Map<String, Row> result = new LinkedHashMap<>();
        IsolationCases.all().forEach((k, v) -> {
            if (v.kind() == kind) {
                result.put(k, v);
            }
        });
        return result;
    }

    private List<Side[]> bothWays() {
        return List.of(new Side[]{platform, partner}, new Side[]{partner, platform});
    }

    private static Side with(Side s, String roles, String caps) {
        return new Side(s.company(), s.tag(), token(UUID.randomUUID(), s.company(), roles, caps), s.keys(),
                s.driverUser(), s.buyer(), s.vehicleIds());
    }

    /** The platform's driver holds DRIVER, a partner's holds FLEET_DRIVER (WS-6 §5.7). */
    private static String driverRole(Side s) {
        return CARRIER.equals(s.company()) ? "DRIVER" : "FLEET_DRIVER";
    }

    private static String token(UUID user, UUID company, String roles, String caps) {
        return TestJwts.bearer(user.toString(), company.toString(), roles, caps);
    }

    private void configure(Side me) throws Exception {
        assertThat(call(me, HttpMethod.PUT, "/api/v1/logistics/planning/params", "{\"timeLimitS\":5,\"depot\":\""
                + me.keys().get("depot") + "\",\"vehicleTypes\":[\"VAN\"],\"includeBackhauls\":true}").status()).isEqualTo(200);
    }

    private long startRun(Side me) throws Exception {
        Answer a = call(me, HttpMethod.POST, "/api/v1/logistics/planning/runs", "{\"date\":\"" + date + "\"}");
        assertThat(a.status()).as(a.body()).isEqualTo(200);
        return Long.parseLong(json.tree(a.body()).path("id").asString());
    }

    private void awaitRun(Side me, long run) {
        long end = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < end) {
            String status = jdbc.queryForObject("SELECT status FROM planning_runs WHERE id = ?", String.class, run);
            if (!Set.of("QUEUED", "MATRIX", "SOLVING").contains(status)) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Run " + run + " of " + me.company() + " did not finish");
    }

    /** Every row of the carrier, as text. */
    private String snapshot(UUID carrier) {
        StringBuilder all = new StringBuilder();
        for (String table : List.of("depots", "vehicles", "drivers", "trips", "shipments", "planning_runs",
                "transport_documents", "planning_params", "crew_rates", "dock_slots")) {
            all.append(table).append('=').append(jdbc.queryForObject("SELECT coalesce(string_agg(x::text, '|' ORDER BY x::text), '')"
                    + " FROM " + table + " x WHERE carrier_company_id = ?", String.class, carrier)).append('\n');
        }
        return all.append(jdbc.queryForObject("SELECT coalesce(string_agg(s::text, '|' ORDER BY s.id), '') FROM trip_stops s "
                + "JOIN trips t ON t.id = s.trip_id WHERE t.carrier_company_id = ?", String.class, carrier)).toString();
    }

    // ------------------------------------------------------------------------------------------- fixture

    /** Letters that occur in no hexadecimal UUID, so a tag in a body always means a row of its carrier. */
    private static String tag() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            sb.append((char) ('G' + ThreadLocalRandom.current().nextInt(20)));
        }
        return sb.toString();
    }

    /**
     * A depot, two vehicles (the first one is on every trip), a driver; a proposed run with a draft trip, an approved
     * trip, a running trip with an order shipment (PoD photo, document) and a direct shipment; a shipment in the pool.
     */
    private Side side(UUID company, String roles, String caps, UUID seller) {
        String tag = tag();
        Map<String, String> k = new HashMap<>();
        UUID buyer = UUID.randomUUID();
        UUID driverUser = UUID.randomUUID();
        List<UUID> vehicleIds = new ArrayList<>();
        tx.executeWithoutResult(st -> {
            DepotEn depot = new DepotEn();
            depot.setId(UUID.randomUUID());
            depot.setCarrierCompanyId(company);
            depot.setCode("D" + tag);
            depot.setName("Baza " + tag);
            depot.setAddress("ul. Bazowa 1");
            depot.setLat(53.42);
            depot.setLng(14.56);
            depots.save(depot);
            k.put("depot", depot.getCode());

            for (String plate : List.of("WX " + tag, "WY " + tag)) {
                VehicleEn v = new VehicleEn();
                v.setId(UUID.randomUUID());
                v.setCarrierCompanyId(company);
                v.setPlate(plate);
                v.setSlug(VehicleEn.slugOf(plate));
                v.setTypeCode("VAN_3_5T");
                v.setDescription("Bus");
                v.setDepotCode(depot.getCode());
                v.setLastLat(52.0);
                v.setLastLng(16.0);
                vehicles.save(v);
                vehicleIds.add(v.getId());
            }
            k.put("vehicle", "wx-" + tag.toLowerCase());
            k.put("ownPlate", "WX " + tag);
            k.put("spareVehicle", "wy-" + tag.toLowerCase());
            k.put("sparePlate", "WY " + tag);

            DriverEn d = new DriverEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(company);
            d.setSlug("drv-" + tag.toLowerCase());
            d.setUserId(driverUser);
            d.setName("Kierowca " + tag);
            d.setPhone("600000000");
            d.setEmail("drv-" + tag.toLowerCase() + "@nexlify.test");
            d.setDepotCode(depot.getCode());
            d.setStatus(DriverStatus.ACTIVE);
            drivers.save(d);
            k.put("driverId", d.getId().toString());
            k.put("driver", d.getSlug());

            Long run = jdbc.queryForObject("SELECT nextval('planning_run_seq')", Long.class);
            jdbc.update("INSERT INTO planning_runs (id, carrier_company_id, delivery_date, status, trigger_kind, params) "
                    + "VALUES (?, ?, ?, 'PROPOSED', 'MANUAL', ?)", run, company, date.plusDays(1),
                    "{\"timeLimitS\":5,\"depot\":\"" + depot.getCode() + "\",\"vehicleTypes\":[\"VAN\"],\"includeBackhauls\":true}");
            k.put("run", run.toString());

            TripEn draft = trip(company, "TD-" + tag, run, TripStatus.DRAFT, vehicleIds.getFirst(), d, depot);
            ShipmentEn planned = shipment(company, seller, buyer, "DP-" + tag, ShipmentKind.ORDER,
                    ShipmentStatus.READY_FOR_PLANNING, null, date.plusDays(1));
            stop(draft, 1, StopKind.PICKUP, planned);
            stop(draft, 2, StopKind.DELIVERY, planned);
            k.put("draft", draft.getNumber());

            TripEn approved = trip(company, "TA-" + tag, null, TripStatus.APPROVED, vehicleIds.getFirst(), d, depot);
            k.put("trip", approved.getNumber());
            k.put("tripId", approved.getId().toString());
            document(company, approved, "CMR-" + tag);

            TripEn live = trip(company, "TL-" + tag, null, TripStatus.IN_PROGRESS, vehicleIds.getFirst(), d, depot);
            k.put("live", live.getNumber());
            ShipmentEn order = shipment(company, seller, buyer, "DS-" + tag, ShipmentKind.ORDER, ShipmentStatus.PICKED_UP,
                    live.getId(), date.plusDays(1));
            ShipmentEn direct = shipment(company, seller, buyer, "DD-" + tag, ShipmentKind.DIRECT, ShipmentStatus.PICKED_UP,
                    live.getId(), date.plusDays(1));
            stop(live, 1, StopKind.PICKUP, order);
            TripStopEn delivery = stop(live, 2, StopKind.DELIVERY, order);
            TripStopEn directDelivery = stop(live, 3, StopKind.DELIVERY, direct);
            k.put("shipment", order.getId().toString());
            k.put("order", order.getOrderId().toString());
            k.put("stop", delivery.getId().toString());
            k.put("directStop", directDelivery.getId().toString());

            ShipmentEn pool = shipment(company, seller, buyer, "DO-" + tag, ShipmentKind.ORDER,
                    ShipmentStatus.READY_FOR_PLANNING, null, date);
            k.put("poolShipment", pool.getId().toString());
            stops.flush();
            UUID slot = UUID.randomUUID();
            jdbc.update("INSERT INTO dock_slots (id, carrier_company_id, slot_date, warehouse_owner_id, warehouse_label, dock, "
                    + "start_at, end_at, status, trip_id) VALUES (?, ?, ?, ?, 'M', 'Rampa 1', ?, ?, 'PROPOSED', ?)", slot,
                    company, date, seller, java.sql.Timestamp.from(TimeSupport.at(date, "08:00")),
                    java.sql.Timestamp.from(TimeSupport.at(date, "09:00")), approved.getId());
            k.put("slot", slot.toString());
            k.put("photo", photos.save(live.getId(), delivery.getId(), "image/png", "a.png", new byte[]{1, 2, 3}, driverUser)
                    .id().toString());
        });
        return new Side(company, tag, token(UUID.randomUUID(), company, roles, caps), k, driverUser, buyer, vehicleIds);
    }

    private TripEn trip(UUID company, String number, Long run, TripStatus status, UUID vehicle, DriverEn d, DepotEn depot) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setCarrierCompanyId(company);
        t.setRunId(run);
        t.setTripDate(date.plusDays(1));
        t.setStatus(status);
        t.setVehicleId(vehicle);
        t.setPlate(number.replaceFirst("^T.-", "WX "));
        t.setVehicleTypeCode("VAN_3_5T");
        t.setVehicleDescription("Bus");
        t.setDriverId(d.getId());
        t.setDriverName(d.getName());
        t.setDepotCode(depot.getCode());
        return trips.saveAndFlush(t);
    }

    private ShipmentEn shipment(UUID company, UUID seller, UUID buyer, String number, ShipmentKind kind,
                                ShipmentStatus status, UUID trip, LocalDate day) {
        ShipmentEn s = new ShipmentEn();
        s.setId(UUID.randomUUID());
        s.setNumber(number);
        s.setKind(kind);
        if (kind == ShipmentKind.DIRECT) {
            s.setSalesOrderId(UUID.randomUUID());
        } else {
            s.setOrderId(UUID.randomUUID());
            s.setWarehouseId(UUID.randomUUID());
        }
        s.setSellerCompanyId(seller);
        s.setBuyerCompanyId(buyer);
        s.setCarrierCompanyId(company);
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
        s.setStatus(status);
        s.setTripId(trip);
        return shipments.saveAndFlush(s);
    }

    private TripStopEn stop(TripEn t, int seq, StopKind kind, ShipmentEn s) {
        TripStopEn st = new TripStopEn();
        st.setId(UUID.randomUUID());
        st.setTripId(t.getId());
        st.setSeq(seq);
        st.setKind(kind);
        st.setCompany(kind == StopKind.PICKUP ? "Nadawca" : "Odbiorca");
        st.setWindowFrom("07:00");
        st.setWindowTo("17:00");
        st.setEta(kind == StopKind.PICKUP ? "08:00" : "10:00");
        st.setLat(53.4);
        st.setLng(14.6);
        st.setStatus(StopStatus.PENDING);
        st.setShipmentIds(json.write(List.of(s.getId().toString())));
        return stops.save(st);
    }

    private void document(UUID company, TripEn trip, String number) {
        TransportDocumentEn doc = new TransportDocumentEn();
        doc.setId(UUID.randomUUID());
        doc.setNumber(number);
        doc.setCarrierCompanyId(company);
        doc.setKind(DocumentKind.CMR);
        doc.setTripId(trip.getId());
        doc.setStatus(DocumentStatus.ISSUED);
        doc.setCreatedAt(java.time.Instant.now());
        documents.save(doc);
    }
}
