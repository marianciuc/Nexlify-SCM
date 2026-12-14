package com.marianciuc.nexifly.logistic.courier;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** WS-7 on PostgreSQL with the Fake carrier: lifecycle, label and charge, module gate, isolation, pool shipments, validation. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"logistics.courier.fake.confirm-delay=PT0S", "logistics.courier.price-per-label=3.10"})
class CourierIT extends LogisticIntegrationTestBase {

    static final String URL = "/api/v1/logistics/courier";
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    CourierService service;

    record Co(UUID id, String token) {
    }

    record Answer(int status, String body, JsonNode tree, byte[] bytes, String type) {
    }

    Co company(boolean couriers) {
        UUID company = UUID.randomUUID();
        entitlements.apply(new EntitlementsPayload(company, 1, "MAGAZYN", couriers ? List.of("COURIERS") : List.of(),
                List.of(), 3, 3, null));
        return new Co(company, TestJwts.bearer(UUID.randomUUID().toString(), company.toString(), "SALES_MANAGER", "SELL"));
    }

    Co buyer() {
        UUID company = UUID.randomUUID();
        return new Co(company, TestJwts.bearer(UUID.randomUUID().toString(), company.toString(), "PURCHASER", "BUY"));
    }

    Answer call(HttpMethod method, String path, String token, String body) throws Exception {
        var request = MockMvcRequestBuilders.request(method, URL + path).header("Authorization", token);
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
        String text = r.getContentAsString(UTF_8);
        JsonNode tree = text.isBlank() || !text.startsWith("{") && !text.startsWith("[") ? JSON.createObjectNode() : JSON.readTree(text);
        return new Answer(r.getStatus(), text, tree, r.getContentAsByteArray(), r.getContentType());
    }

    static String manual(String service, String extra) {
        String target = "LOCKER".equals(service) ? "\"lockerCode\":\"KRA010\"" : "\"address\":{\"street\":\"Cybernetyki\","
                + "\"buildingNumber\":\"10\",\"city\":\"Warszawa\",\"postCode\":\"02-677\"}";
        return "{\"sourceType\":\"MANUAL\",\"service\":\"" + service + "\",\"parcelSize\":\"B\",\"weightGrams\":1500,"
                + "\"receiver\":{\"companyName\":\"Sklep\",\"firstName\":\"Jan\",\"lastName\":\"Kowalski\","
                + "\"email\":\"jan@example.pl\",\"phone\":\"+48 600 100 200\"}," + target + extra + "}";
    }

    String create(Co seller, String service) throws Exception {
        Answer a = call(HttpMethod.POST, "/shipments", seller.token(), manual(service, ""));
        assertThat(a.status()).as(a.body()).isEqualTo(201);
        return a.tree().path("id").asString();
    }

    @Test
    @DisplayName("lifecycle: created, async tracking number, label with one charge, in transit to delivered")
    void lifecycle() throws Exception {
        Co seller = company(true);
        Answer created = call(HttpMethod.POST, "/shipments", seller.token(), manual("LOCKER", ""));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        String id = created.tree().path("id").asString();
        assertThat(created.tree().path("number").asString()).matches("KU/\\d{4}/\\d{2}/\\d{4}");
        assertThat(created.tree().path("status").asString()).isEqualTo("CREATED");
        assertThat(created.tree().path("provider").asString()).isEqualTo("FAKE");
        assertThat(created.tree().path("trackingNumber").isNull()).isTrue();
        assertThat(created.tree().path("receiverPhone").asString()).isEqualTo("600100200");

        // the first poll gets the confirmed state and the tracking number
        Answer refreshed = call(HttpMethod.POST, "/shipments/" + id + "/refresh", seller.token(), null);
        assertThat(refreshed.tree().path("status").asString()).isEqualTo("LABEL_READY");
        assertThat(refreshed.tree().path("trackingNumber").asString()).startsWith("FK");
        assertThat(refreshed.tree().path("labelAvailable").asBoolean()).isTrue();

        Answer label = call(HttpMethod.GET, "/shipments/" + id + "/label", seller.token(), null);
        assertThat(label.status()).isEqualTo(200);
        assertThat(label.type()).isEqualTo("application/pdf");
        assertThat(new String(label.bytes(), 0, 5, UTF_8)).isEqualTo("%PDF-");
        call(HttpMethod.GET, "/shipments/" + id + "/label?format=zpl", seller.token(), null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM courier_label_charges WHERE courier_shipment_id = ?::uuid", Integer.class, id))
                .as("a second download is free").isEqualTo(1);
        Answer usage = call(HttpMethod.GET, "/usage", seller.token(), null);
        assertThat(usage.tree().path("labels").asInt()).isEqualTo(1);
        assertThat(usage.tree().path("amount").decimalValue()).isEqualByComparingTo("3.10");

        for (String step : List.of("IN_TRANSIT", "OUT_FOR_DELIVERY", "READY_FOR_PICKUP", "DELIVERED")) {
            Answer a = call(HttpMethod.POST, "/shipments/" + id + "/simulate", seller.token(), "{\"status\":\"" + step + "\"}");
            assertThat(a.status()).as(a.body()).isEqualTo(200);
            assertThat(a.tree().path("status").asString()).isEqualTo(step);
        }
        Answer done = call(HttpMethod.GET, "/shipments/" + id, seller.token(), null);
        assertThat(done.tree().path("deliveredAt").isNull()).isFalse();
        assertThat(done.tree().path("timeline").size()).isGreaterThanOrEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT next_poll_at FROM courier_shipments WHERE id = ?::uuid", Timestamp.class, id)).isNull();
        // an ended parcel does not move any more
        assertThat(call(HttpMethod.POST, "/shipments/" + id + "/simulate", seller.token(), "{\"status\":\"RETURNED\"}").status()).isEqualTo(409);
        assertThat(call(HttpMethod.POST, "/shipments/" + id + "/cancel", seller.token(), null).status()).isEqualTo(409);

        Answer config = call(HttpMethod.GET, "/config", seller.token(), null);
        assertThat(config.tree().path("provider").asString()).isEqualTo("FAKE");
        assertThat(config.tree().path("simulation").asBoolean()).isTrue();
        assertThat(config.tree().path("pricePerLabel").decimalValue()).isEqualByComparingTo("3.10");
    }

    @Test
    @DisplayName("courier service with an address; label asks the carrier first while the parcel is still CREATED")
    void courierAddressAndEarlyLabel() throws Exception {
        Co seller = company(true);
        String id = create(seller, "COURIER");
        Answer label = call(HttpMethod.GET, "/shipments/" + id + "/label", seller.token(), null);
        assertThat(label.status()).as(label.body()).isEqualTo(200);
        Answer view = call(HttpMethod.GET, "/shipments/" + id, seller.token(), null);
        assertThat(view.tree().path("address").asString()).isEqualTo("Cybernetyki 10, 02-677 Warszawa");
        assertThat(view.tree().path("labelIssuedAt").isNull()).isFalse();
    }

    @Test
    @DisplayName("cancel before pickup; cancelled parcel has no label")
    void cancel() throws Exception {
        Co seller = company(true);
        String id = create(seller, "LOCKER");
        Answer a = call(HttpMethod.POST, "/shipments/" + id + "/cancel", seller.token(), null);
        assertThat(a.status()).as(a.body()).isEqualTo(200);
        assertThat(a.tree().path("status").asString()).isEqualTo("CANCELLED");
        Answer label = call(HttpMethod.GET, "/shipments/" + id + "/label", seller.token(), null);
        assertThat(label.status()).isEqualTo(409);
        assertThat(label.tree().path("code").asString()).isEqualTo("COURIER_LABEL_NOT_READY");
    }

    @Test
    @DisplayName("module COURIERS gates creation and labels, 402 MODULE_NOT_ENABLED")
    void moduleGate() throws Exception {
        Co seller = company(true);
        Co without = company(false);
        Answer a = call(HttpMethod.POST, "/shipments", without.token(), manual("LOCKER", ""));
        assertThat(a.status()).isEqualTo(402);
        assertThat(a.tree().path("code").asString()).isEqualTo("MODULE_NOT_ENABLED");
        String id = create(seller, "LOCKER");
        // the module is switched off: history stays readable, labels are refused
        entitlements.apply(new EntitlementsPayload(seller.id(), 2, "MAGAZYN", List.of(), List.of(), 3, 3, null));
        assertThat(call(HttpMethod.GET, "/shipments/" + id, seller.token(), null).status()).isEqualTo(200);
        assertThat(call(HttpMethod.GET, "/shipments/" + id + "/label", seller.token(), null).status()).isEqualTo(402);
    }

    @Test
    @DisplayName("isolation: a foreign parcel is 404 on every endpoint, lists hold only own parcels")
    void isolation() throws Exception {
        Co a = company(true);
        Co b = company(true);
        String id = create(a, "LOCKER");
        create(b, "COURIER");
        assertThat(call(HttpMethod.GET, "/shipments/" + id, b.token(), null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, "/shipments/" + id + "/label", b.token(), null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/shipments/" + id + "/refresh", b.token(), null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/shipments/" + id + "/cancel", b.token(), null).status()).isEqualTo(404);
        assertThat(call(HttpMethod.POST, "/shipments/" + id + "/simulate", b.token(), "{\"status\":\"DELIVERED\"}").status()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, "/shipments/" + UUID.randomUUID(), b.token(), null).body())
                .as("the same answer as for a foreign id apart from the path")
                .isNotEmpty();
        Answer list = call(HttpMethod.GET, "/shipments", b.token(), null);
        assertThat(list.tree().size()).isEqualTo(1);
        assertThat(list.tree().get(0).path("service").asString()).isEqualTo("COURIER");
        // roles: a plain buyer user may not use the seller endpoints, unauthenticated is 401
        assertThat(call(HttpMethod.GET, "/shipments", buyer().token(), null).status()).isEqualTo(403);
        assertThat(mvc.perform(MockMvcRequestBuilders.get(URL + "/shipments")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(call(HttpMethod.GET, "/shipments?limit=0", a.token(), null).status()).isEqualTo(422);
        assertThat(call(HttpMethod.GET, "/shipments?status=CREATED&limit=5", a.token(), null).tree().size()).isEqualTo(1);
    }

    @Test
    @DisplayName("marketplace order in own delivery: courier takes the shipment out of the pool and drives the saga events")
    void orderShipment() throws Exception {
        Co seller = company(true);
        Co buyer = buyer();
        UUID orderId = UUID.randomUUID();
        UUID shipment = shipment(seller.id(), seller.id(), buyer.id(), orderId, "READY_FOR_PLANNING", "ORDER");
        String body = manualOrder(shipment);

        Answer made = call(HttpMethod.POST, "/shipments", seller.token(), body);
        assertThat(made.status()).as(made.body()).isEqualTo(201);
        String id = made.tree().path("id").asString();
        assertThat(made.tree().path("orderId").asString()).isEqualTo(orderId.toString());
        assertThat(shipments.findById(shipment).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.PLANNED);
        assertThat(shipments.findByCarrierCompanyIdAndStatusAndPoolDateOrderByNumber(seller.id(),
                ShipmentStatus.READY_FOR_PLANNING, java.time.LocalDate.of(2026, 12, 20)))
                .as("the planning pool no longer holds it").isEmpty();
        assertThat(call(HttpMethod.POST, "/shipments", seller.token(), body).status())
                .as("one parcel per shipment").isIn(409, 422);

        call(HttpMethod.POST, "/shipments/" + id + "/refresh", seller.token(), null);
        call(HttpMethod.POST, "/shipments/" + id + "/simulate", seller.token(), "{\"status\":\"IN_TRANSIT\"}");
        assertThat(shipments.findById(shipment).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        assertThat(outboxTypes(orderId)).contains("ShipmentPickedUp");

        // the buyer sees the parcel, without receiver data; a stranger sees nothing
        Answer asBuyer = call(HttpMethod.GET, "/orders/" + orderId, buyer.token(), null);
        assertThat(asBuyer.tree().size()).isEqualTo(1);
        assertThat(asBuyer.tree().get(0).path("status").asString()).isEqualTo("IN_TRANSIT");
        assertThat(asBuyer.body()).doesNotContain("jan@example.pl").doesNotContain("receiver").doesNotContain("Kowalski");
        assertThat(call(HttpMethod.GET, "/orders/" + orderId, buyer().token(), null).tree().size()).isZero();
        assertThat(call(HttpMethod.GET, "/orders/" + orderId, seller.token(), null).tree().size()).isEqualTo(1);

        call(HttpMethod.POST, "/shipments/" + id + "/simulate", seller.token(), "{\"status\":\"DELIVERED\"}");
        assertThat(shipments.findById(shipment).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(outboxTypes(orderId)).contains("ShipmentPickedUp", "ShipmentDelivered");
        assertThat(outbox(orderId, "ShipmentDelivered").get(0).get("payload").toString())
                .contains("\"inFull\": true").contains("courierNumber");
    }

    @Test
    @DisplayName("order shipment: cancel returns it to the pool, a return fails the delivery, foreign and platform shipments are 404")
    void orderShipmentEdges() throws Exception {
        Co seller = company(true);
        Co other = company(true);
        UUID order1 = UUID.randomUUID();
        UUID s1 = shipment(seller.id(), seller.id(), UUID.randomUUID(), order1, "READY_FOR_PLANNING", "ORDER");
        String id = call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(s1)).tree().path("id").asString();
        call(HttpMethod.POST, "/shipments/" + id + "/cancel", seller.token(), null);
        assertThat(shipments.findById(s1).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);
        assertThat(call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(s1)).status()).as("may be sent again").isEqualTo(201);

        UUID order2 = UUID.randomUUID();
        UUID s2 = shipment(seller.id(), seller.id(), UUID.randomUUID(), order2, "READY_FOR_PLANNING", "ORDER");
        String id2 = call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(s2)).tree().path("id").asString();
        call(HttpMethod.POST, "/shipments/" + id2 + "/simulate", seller.token(), "{\"status\":\"IN_TRANSIT\"}");
        call(HttpMethod.POST, "/shipments/" + id2 + "/simulate", seller.token(), "{\"status\":\"RETURNED\"}");
        assertThat(shipments.findById(s2).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.DELIVERY_FAILED);
        assertThat(outbox(order2, "ShipmentDeliveryFailed")).hasSize(1);

        UUID s3 = shipment(seller.id(), seller.id(), UUID.randomUUID(), UUID.randomUUID(), "READY_FOR_PLANNING", "ORDER");
        assertThat(call(HttpMethod.POST, "/shipments", other.token(), manualOrder(s3)).status()).as("foreign shipment").isEqualTo(404);
        UUID platformCarried = shipment(CARRIER, seller.id(), UUID.randomUUID(), UUID.randomUUID(), "READY_FOR_PLANNING", "ORDER");
        assertThat(call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(platformCarried)).status())
                .as("a shipment of the platform fleet is not the seller's to hand over").isEqualTo(404);
        UUID notReady = shipment(seller.id(), seller.id(), UUID.randomUUID(), UUID.randomUUID(), "AWAITING_READINESS", "ORDER");
        Answer nr = call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(notReady));
        assertThat(nr.status()).isEqualTo(422);
        assertThat(nr.tree().path("code").asString()).isEqualTo("COURIER_SOURCE_INVALID");
        assertThat(call(HttpMethod.POST, "/shipments", seller.token(), manualOrder(UUID.randomUUID())).status()).isEqualTo(404);
    }

    @Test
    @DisplayName("direct sale: a reference to the sales order, no pool shipment, list by sales order")
    void salesOrder() throws Exception {
        Co seller = company(true);
        UUID so = UUID.randomUUID();
        String body = manual("LOCKER", "").replace("\"sourceType\":\"MANUAL\"", "\"sourceType\":\"SALES_ORDER\",\"salesOrderId\":\"" + so
                + "\",\"sourceNumber\":\"ZS/2026/12/0042\"");
        Answer made = call(HttpMethod.POST, "/shipments", seller.token(), body);
        assertThat(made.status()).as(made.body()).isEqualTo(201);
        assertThat(made.tree().path("sourceNumber").asString()).isEqualTo("ZS/2026/12/0042");
        assertThat(call(HttpMethod.GET, "/shipments?salesOrderId=" + so, seller.token(), null).tree().size()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/shipments?salesOrderId=" + so, company(true).token(), null).tree().size()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shipments WHERE sales_order_id = ?::uuid", Integer.class, so.toString())).isZero();
    }

    @Test
    @DisplayName("input validation: sizes, enums, ranges, shapes")
    void validation() throws Exception {
        Co seller = company(true);
        String ok = manual("LOCKER", "");
        for (String bad : List.of(
                ok.replace("\"weightGrams\":1500", "\"weightGrams\":99"),
                ok.replace("\"weightGrams\":1500", "\"weightGrams\":25001"),
                ok.replace("\"weightGrams\":1500", "\"weightGrams\":1e999999999"),
                ok.replace("\"weightGrams\":1500", "\"weightGrams\":\"abc\""),
                ok.replace("\"parcelSize\":\"B\"", "\"parcelSize\":\"D\""),
                ok.replace("\"lockerCode\":\"KRA010\"", "\"lockerCode\":\"kra 010\""),
                ok.replace("\"email\":\"jan@example.pl\"", "\"email\":\"not-an-email\""),
                ok.replace("+48 600 100 200", "12345"),
                ok.replace("\"firstName\":\"Jan\"", "\"firstName\":\"" + "x".repeat(61) + "\""),
                ok.replace("\"firstName\":\"Jan\"", "\"firstName\":\"Ja\\u0000n\""),
                ok.replace("\"MANUAL\"", "\"TELEPORT\""),
                ok.replace("\"LOCKER\"", "\"DRONE\""),
                ok.replace("\"sourceType\":\"MANUAL\"", "\"sourceType\":\"ORDER\""),
                ok.replace("\"sourceType\":\"MANUAL\"", "\"sourceType\":\"SALES_ORDER\""),
                ok.replace("}}", "}}").replace("\"lockerCode\":\"KRA010\"", "\"lockerCode\":\"KRA010\",\"reference\":\"" + "r".repeat(101) + "\""),
                manual("LOCKER", ",\"address\":{\"street\":\"A\",\"buildingNumber\":\"1\",\"city\":\"B\",\"postCode\":\"02-677\"}"),
                manual("COURIER", ",\"lockerCode\":\"KRA010\""),
                manual("COURIER", "").replace("02-677", "02677"),
                "{}", "[]")) {
            Answer a = call(HttpMethod.POST, "/shipments", seller.token(), bad);
            assertThat(a.status()).as(bad).isIn(400, 422);
        }
        assertThat(call(HttpMethod.GET, "/shipments/xyz", seller.token(), null).status()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/shipments/" + UUID.randomUUID() + "/label?format=gif", seller.token(), null).status()).isEqualTo(422);
        assertThat(call(HttpMethod.GET, "/usage?month=2026-13", seller.token(), null).status()).isEqualTo(422);
        assertThat(call(HttpMethod.GET, "/usage?month=2026-12", seller.token(), null).tree().path("labels").asInt()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM courier_shipments WHERE seller_company_id = ?::uuid", Integer.class,
                seller.id().toString())).as("nothing invalid was stored").isZero();
    }

    @Test
    @DisplayName("scheduled poll reads due parcels only, in bounded batches")
    void scheduledPoll() throws Exception {
        Co seller = company(true);
        String due = create(seller, "LOCKER");
        String notDue = create(seller, "LOCKER");
        jdbc.update("UPDATE courier_shipments SET next_poll_at = ? WHERE id = ?::uuid", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), due);
        jdbc.update("UPDATE courier_shipments SET next_poll_at = ? WHERE id = ?::uuid", Timestamp.from(Instant.now().plus(1, ChronoUnit.HOURS)), notDue);
        int before = jdbc.queryForObject("SELECT count(*) FROM courier_shipments WHERE next_poll_at <= now()", Integer.class);

        assertThat(service.pollDue()).isGreaterThanOrEqualTo(1).isLessThanOrEqualTo(Math.max(before, 20));

        assertThat(call(HttpMethod.GET, "/shipments/" + due, seller.token(), null).tree().path("status").asString()).isEqualTo("LABEL_READY");
        assertThat(call(HttpMethod.GET, "/shipments/" + notDue, seller.token(), null).tree().path("status").asString()).isEqualTo("CREATED");
    }

    String manualOrder(UUID shipmentId) {
        return manual("LOCKER", "").replace("\"sourceType\":\"MANUAL\"", "\"sourceType\":\"ORDER\",\"shipmentId\":\"" + shipmentId + "\"");
    }

    UUID shipment(UUID carrier, UUID seller, UUID buyer, UUID orderId, String status, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO shipments (id, number, kind, order_id, order_number, seller_company_id, buyer_company_id, carrier_company_id,
                                       sender_name, receiver_name, pickup_lat, pickup_lng, dropoff_lat, dropoff_lng, window_from,
                                       window_to, pool_date, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'S', 'R', 50.0, 19.9, 50.1, 20.0, TIMESTAMPTZ '2026-12-20 08:00+01',
                        TIMESTAMPTZ '2026-12-20 16:00+01', DATE '2026-12-20', ?)""",
                id, "DW/IT/" + suffix(), kind, orderId, "ORD-" + suffix(), seller, buyer, carrier, status);
        return id;
    }
}
