package com.marianciuc.nexifly.logistic.carrier;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How every logistic endpoint keeps the carriers apart (WS-6). {@code CarrierIsolationIT} fails for a mapping that is
 * not listed here, so a new endpoint has to state its isolation rule; most rules are then exercised from this table.
 *
 * <p>Placeholders of a template ({@code {vehicle}}, {@code {trip}}…) are keys of the addressed carrier's fixture;
 * {@code {own*}} are keys of the caller's own one.
 */
final class IsolationCases {

    enum Case {
        /** Reads without a key: only rows of the caller's carrier. */
        OWN_LIST,
        /** Reads and writes by key: a foreign key answers exactly like one that does not exist. */
        OWN_OBJECT,
        /** Writes without a key: change rows of the caller's carrier only. */
        OWN_WRITE,
        /** Functions of the platform carrier: 403 {@code FLEET_ACCESS_DENIED} for a partner. */
        PLATFORM_ONLY,
        /** Settings of a partner fleet (WS-6 §5.12): 403 {@code FLEET_ACCESS_DENIED} for the platform carrier. */
        PARTNER_ONLY,
        /** Service-to-service endpoints: SYSTEM_INTERNAL only, a user token (any company) is 403. */
        SYSTEM_INTERNAL,
        /** Driver app: the trips of the caller's own profile. */
        DRIVER_OWN,
        /** Proof of delivery: §5.15, 403 {@code POD_ACCESS_DENIED}. */
        POD_RULES,
        /** Order side: parties and carrier of the shipment, 404 otherwise. */
        ORDER_PARTY,
        /** Seller's loading day: slots of the caller's own warehouses, 404 otherwise. */
        WAREHOUSE_OWN,
        /** WS-7 courier parcels: keyed by the seller company of the token, a foreign id is 404; exercised by CourierIT. */
        COURIER_OWN,
        /** Nothing carrier-owned in the answer. */
        PUBLIC_GEO
    }

    /** @param path request path (and query) template; with placeholders */
    record Row(Case kind, String path, String body) {
    }

    private static final String L = "/api/v1/logistics";
    private static final Map<String, Row> ROWS = new LinkedHashMap<>();

    private IsolationCases() {
    }

    static Map<String, Row> all() {
        return ROWS;
    }

    private static void row(Case kind, String mapping, String path, String body) {
        int space = mapping.indexOf(' ');
        at(kind, mapping.substring(0, space + 1) + L + mapping.substring(space + 1), L + path, body);
    }

    private static void at(Case kind, String mapping, String path, String body) {
        if (ROWS.put(mapping, new Row(kind, path, body)) != null) {
            throw new IllegalStateException("Listed twice: " + mapping);
        }
    }

    private static void list(String path, String query) {
        row(Case.OWN_LIST, "GET " + path, path + query, null);
    }

    private static void object(String mapping, String path, String body) {
        row(Case.OWN_OBJECT, mapping, path, body);
    }

    private static void write(String mapping, String body) {
        row(Case.OWN_WRITE, mapping, mapping.substring(mapping.indexOf(' ') + 1), body);
    }

    private static void platform(String mapping, String path, String body) {
        row(Case.PLATFORM_ONLY, mapping, path, body);
    }

    static {
        list("/scope", "");
        list("/reports", "?month={month}");
        list("/pool", "");
        list("/vehicles/live", "");
        list("/vehicles", "");
        list("/drivers", "");
        list("/depots", "");
        list("/documents", "");
        list("/planning/pool", "?date={date}");
        list("/planning/runs", "");
        list("/planning/fleet", "?date={date}");
        list("/planning/params", "");
        list("/planning/settings/crew-rates", "");
        list("/trips", "");
        list("/audit", "");

        object("GET /vehicles/{id}", "/vehicles/{vehicle}", null);
        object("PUT /vehicles/{id}", "/vehicles/{vehicle}",
                "{\"plate\":\"{newPlate}\",\"typeCode\":\"VAN_3_5T\",\"depot\":\"{ownDepot}\"}");
        object("POST /vehicles/{slug}/retire", "/vehicles/{spareVehicle}/retire", null);
        object("PUT /depots/{code}", "/depots/{depot}",
                "{\"name\":\"{newDepot} · Nowa\",\"address\":\"ul. Nowa 1\",\"coordinates\":\"53.4, 14.5\"}");
        object("GET /trips/{tripId}", "/trips/{trip}", null);
        object("GET /trips/{tripId}/documents", "/trips/{trip}/documents", null);
        object("POST /trips/{tripId}/assignment", "/trips/{trip}/assignment", "{\"plate\":\"{ownSpare}\"}");
        object("POST /trips/{tripId}/cancel", "/trips/{trip}/cancel", null);
        object("GET /planning/runs/{runId}", "/planning/runs/{run}", null);
        object("GET /planning/runs/{runId}/geometry", "/planning/runs/{run}/geometry", null);
        object("POST /planning/runs/{runId}/approve", "/planning/runs/{run}/approve", null);
        object("POST /planning/runs/{runId}/reject", "/planning/runs/{run}/reject", "{\"reason\":\"OTHER\"}");
        object("POST /planning/runs/{runId}/trips/{tripId}/reorder", "/planning/runs/{run}/trips/{draft}/reorder",
                "{\"index\":9,\"direction\":\"down\"}");

        write("POST /vehicles", "{\"plate\":\"{newPlate}\",\"typeCode\":\"VAN_3_5T\",\"depot\":\"{ownDepot}\"}");
        write("POST /depots", "{\"name\":\"{newDepot} · Nowa\",\"address\":\"ul. Nowa 1\",\"coordinates\":\"53.4, 14.5\"}");
        write("POST /planning/runs", "{\"date\":\"{date}\"}");
        write("PUT /planning/params", "{\"timeLimitS\":5,\"depot\":\"{ownDepot}\",\"vehicleTypes\":[\"VAN\"],"
                + "\"includeBackhauls\":true}");
        write("PUT /planning/settings/crew-rates",
                "{\"overnightAllowance\":181,\"secondDriverPerHour\":46,\"overtimeFactor\":1.6}");

        platform("GET /pool/transfers", "/pool/transfers", null);
        platform("PUT /vehicle-types/{code}", "/vehicle-types/VAN_3_5T", "{\"code\":\"VAN_3_5T\",\"label\":\"Van\","
                + "\"payloadKg\":1000,\"pallets\":8,\"ldm\":4.2,\"profile\":\"car\",\"ratePerKm\":2,\"ratePerHour\":50,"
                + "\"co2PerKm\":0.2,\"sealRequired\":false}");
        object("PUT /drivers/{slug}", "/drivers/{driver}", "{\"depot\":\"{ownDepot}\",\"categories\":[\"B\",\"C\"]}");
        platform("POST /drivers/invitations", "/drivers/invitations",
                "{\"name\":\"Anna\",\"phone\":\"600\",\"email\":\"anna@partner.test\"}");
        platform("GET /dock-board", "/dock-board", null);
        platform("POST /dock-board/remind", "/dock-board/remind", null);
        platform("GET /shipments/at-risk", "/shipments/at-risk", null);
        platform("POST /shipments/{id}/at-risk-actions", "/shipments/{shipment}/at-risk-actions",
                "{\"action\":\"NOTIFY\"}");
        platform("GET /planning/settings", "/planning/settings", null);
        row(Case.PARTNER_ONLY, "GET /self-delivery", "/self-delivery", null);
        row(Case.PARTNER_ONLY, "PUT /self-delivery", "/self-delivery", "{\"enabled\":false,\"radiusKm\":40}");

        for (String m : new String[] {"GET /courier/config", "GET /courier/shipments", "POST /courier/shipments",
                "GET /courier/shipments/{id}", "POST /courier/shipments/{id}/refresh", "POST /courier/shipments/{id}/cancel",
                "POST /courier/shipments/{id}/simulate", "GET /courier/shipments/{id}/label", "GET /courier/usage",
                "GET /courier/orders/{orderId}"}) {
            row(Case.COURIER_OWN, m, m.substring(m.indexOf(' ') + 1), null);
        }

        row(Case.DRIVER_OWN, "GET /driver/trip/today", "/driver/trip/today", null);
        row(Case.DRIVER_OWN, "GET /driver/trip/leg", "/driver/trip/leg", null);
        row(Case.DRIVER_OWN, "POST /driver/trips/{tripId}/events", "/driver/trips/{live}/events",
                "{\"id\":\"{uuid}\",\"type\":\"TRIP_STARTED\",\"payload\":{}}");
        row(Case.DRIVER_OWN, "POST /driver/events", "/driver/events",
                "{\"id\":\"{uuid}\",\"type\":\"TRIP_STARTED\",\"tripId\":\"{live}\",\"payload\":{}}");
        row(Case.DRIVER_OWN, "POST /driver/positions", "/driver/positions", "{\"lat\":50.5,\"lng\":17.5,\"speedKmh\":40}");
        row(Case.DRIVER_OWN, "POST /driver/stops/{stopId}/pod/photos", "/driver/stops/{stop}/pod/photos", null);

        row(Case.POD_RULES, "GET /stops/{stopId}/pod/photos", "/stops/{stop}/pod/photos", null);
        row(Case.POD_RULES, "GET /orders/{orderId}/pod/photos", "/orders/{order}/pod/photos", null);
        row(Case.POD_RULES, "GET /pod/photos/{photoId}", "/pod/photos/{photo}", null);

        row(Case.ORDER_PARTY, "GET /shipments", "/shipments?orderId={order}", null);
        row(Case.ORDER_PARTY, "GET /shipments/{orderId}/tracking", "/shipments/{order}/tracking", null);
        row(Case.ORDER_PARTY, "POST /shipments/{shipmentId}/ready", "/shipments/{poolShipment}/ready", null);
        row(Case.ORDER_PARTY, "POST /orders/{orderId}/ready", "/orders/{order}/ready", null);

        String d = "/api/v1/dock-slots";
        at(Case.WAREHOUSE_OWN, "GET " + d + "/today", d + "/today", null);
        at(Case.WAREHOUSE_OWN, "POST " + d + "/confirm", d + "/confirm", "{\"ids\":[\"{slot}\"]}");
        at(Case.WAREHOUSE_OWN, "POST " + d + "/{slotId}/change-request", d + "/{slot}/change-request",
                "{\"start\":\"{date}T09:00:00Z\",\"end\":\"{date}T10:00:00Z\",\"reason\":\"x\"}");
        at(Case.WAREHOUSE_OWN, "POST " + d + "/{slotId}/start", d + "/{slot}/start", null);
        at(Case.WAREHOUSE_OWN, "POST " + d + "/{slotId}/scans", d + "/{slot}/scans", "{\"code\":\"1\"}");
        at(Case.WAREHOUSE_OWN, "POST " + d + "/{slotId}/complete", d + "/{slot}/complete", "{\"sealNo\":\"1\"}");

        at(Case.SYSTEM_INTERNAL, "GET /api/v1/internal/logistics/companies/{companyId}/transport-usage",
                "/api/v1/internal/logistics/companies/00000000-0000-0000-0000-0000000000ee/transport-usage", null);

        row(Case.PUBLIC_GEO, "GET /vehicle-types", "/vehicle-types", null);
        row(Case.PUBLIC_GEO, "POST /quotes", "/quotes", "{\"totalWeightKg\":500,\"dropOff\":{\"lat\":54.35,\"lon\":18.65}}");
        at(Case.PUBLIC_GEO, "GET /api/v1/geo/geocode", "/api/v1/geo/geocode?city=Szczecin", null);
    }
}
