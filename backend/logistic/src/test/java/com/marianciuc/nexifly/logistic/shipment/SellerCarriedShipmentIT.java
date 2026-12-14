package com.marianciuc.nexifly.logistic.shipment;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.RunTrigger;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import com.marianciuc.nexifly.logistic.messaging.InventoryEventsListener;
import com.marianciuc.nexifly.logistic.messaging.LogisticsCommandsListener;
import com.marianciuc.nexifly.logistic.ops.QuoteService;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryDtos.SelfDeliveryInput;
import com.marianciuc.nexifly.logistic.selfdelivery.SelfDeliveryService;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverEvent;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import com.marianciuc.nexifly.logistic.trip.DriverService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * WS-6 §5.12: {@code CreateShipments} takes the carrier from the quote row. A seller quote puts the shipment (number
 * {@code DW/…}) into the seller's pool, anything else stays with the platform fleet.
 */
@TestPropertySource(properties = "logistics.partner.min-run-interval=PT0S")
class SellerCarriedShipmentIT extends LogisticIntegrationTestBase {

    @Autowired
    LogisticsCommandsListener commands;
    @Autowired
    InventoryEventsListener inventory;
    @Autowired
    ShipmentRepository shipments;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    SelfDeliveryService selfDelivery;
    @Autowired
    QuoteService quoteService;
    @Autowired
    PlanningRunService planning;
    @Autowired
    DriverService driverService;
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
    Json json;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    LocalDate date = nextTuesday();

    static LocalDate nextTuesday() {
        LocalDate d = LocalDate.now().plusDays(60);
        while (d.getDayOfWeek() != DayOfWeek.TUESDAY) {
            d = d.plusDays(1);
        }
        return d;
    }

    /** A seller on its own fleet: TRANSPORT, Kraków warehouse and depot, a van, an active driver, "Dostawa własna" on. */
    record Seller(UUID company, UUID warehouse, UUID driverUser, CarrierScope scope) {
    }

    Seller seller(boolean enabled) {
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID driverUser = UUID.randomUUID();
        String tag = suffix();
        entitlements.apply(new EntitlementsPayload(company, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        jdbc.update("""
                INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng)
                VALUES (?, ?, 'KRK1', 'Mega-Trade', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167)""", warehouse, company);
        tx.executeWithoutResult(st -> {
            DepotEn d = new DepotEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(company);
            d.setCode("KRK");
            d.setName("Baza Kraków");
            d.setAddress("ul. Półłanki 18, Kraków");
            d.setLat(50.0275);
            d.setLng(20.0167);
            depots.save(d);
            VehicleEn v = new VehicleEn();
            v.setId(UUID.randomUUID());
            v.setCarrierCompanyId(company);
            v.setPlate("KR " + tag);
            v.setSlug(VehicleEn.slugOf(v.getPlate()));
            v.setTypeCode("VAN_3_5T");
            v.setDescription("Bus");
            v.setDepotCode("KRK");
            vehicles.save(v);
            DriverEn dr = new DriverEn();
            dr.setId(UUID.randomUUID());
            dr.setCarrierCompanyId(company);
            dr.setSlug("drv-" + tag.toLowerCase());
            dr.setUserId(driverUser);
            dr.setName("Kierowca " + tag);
            dr.setPhone("600000000");
            dr.setEmail("drv-" + tag.toLowerCase() + "@nexlify.test");
            dr.setDepotCode("KRK");
            dr.setStatus(DriverStatus.ACTIVE);
            drivers.save(dr);
        });
        CarrierScope scope = new CarrierScope(company, CarrierKind.PARTNER, UUID.randomUUID(), "fleet@megatrade.pl");
        tx.executeWithoutResult(st -> selfDelivery.update(scope, new SelfDeliveryInput(enabled, "KRK", 50, "60.00", "2.20", 1, null)));
        return new Seller(company, warehouse, driverUser, scope);
    }

    /** The quote of a drop-off in Kraków; {@code allow} is the flag of the cart. */
    UUID quote(Seller s, boolean allow) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("sellerCompanyId", s.company().toString());
        req.put("buyerCompanyId", UUID.randomUUID().toString());
        req.put("pickupWarehouseId", s.warehouse().toString());
        req.put("dropOff", Map.of("lat", 50.0700, "lon", 19.9600));
        req.put("totalWeightKg", 400);
        req.put("allowSellerCarrier", allow);
        return UUID.fromString(quoteService.quote(json.tree(json.write(req))).get("quoteId").toString());
    }

    /** The quote of the platform fleet needs a platform depot. */
    UUID platformQuote(Seller s) {
        if (depots.findByCarrierCompanyIdAndCode(CARRIER, "SZZ").isEmpty()) {
            DepotEn d = new DepotEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(CARRIER);
            d.setCode("SZZ");
            d.setName("SZZ · Szczecin");
            d.setAddress("ul. Portowa 1, 70-001 Szczecin");
            d.setLat(53.43);
            d.setLng(14.55);
            depots.save(d);
        }
        return quote(s, false);
    }

    String envelope(String type, Object payload) {
        return json.write(Map.of("eventId", UUID.randomUUID().toString(), "eventType", type, "eventVersion", 1,
                "producer", "it", "payload", payload));
    }

    Map<String, Object> createShipments(Seller s, UUID orderId, UUID quoteId, String mode) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", orderId.toString());
        p.put("orderNumber", "ZAM/IT/" + suffix());
        p.put("sellerCompanyId", s.company().toString());
        p.put("buyerCompanyId", UUID.randomUUID().toString());
        p.put("buyerName", "Sklep Kraków");
        p.put("dropOff", Map.of("address", "ul. Długa 5, 31-147 Kraków", "lat", 50.0700, "lon", 19.9600));
        p.put("window", Map.of("from", date + "T08:00:00+01:00", "to", date + "T14:00:00+01:00"));
        p.put("deliveryPriceNet", Map.of("amount", "78.48", "currency", "PLN"));
        p.put("pickups", List.of(Map.of("warehouseId", s.warehouse().toString(),
                "lines", List.of(Map.of("offerId", "o-1", "qty", 60)))));
        if (quoteId != null) {
            p.put("quoteId", quoteId.toString());
        }
        if (mode != null) {
            p.put("deliveryMode", mode);
        }
        return p;
    }

    ShipmentEn create(Seller s, UUID quoteId, String mode) {
        UUID orderId = UUID.randomUUID();
        commands.onMessage(envelope("CreateShipments", createShipments(s, orderId, quoteId, mode)));
        return shipments.findByOrderIdOrderByCreatedAt(orderId).getFirst();
    }

    // ------------------------------------------------------------------------------------------- carrier

    @Test
    void sellerQuoteShipsWithSeller() {
        Seller s = seller(true);
        UUID quote = quote(s, true);

        ShipmentEn sh = create(s, quote, "SELLER");

        assertThat(sh.getCarrierCompanyId()).isEqualTo(s.company());
        assertThat(sh.getSellerCompanyId()).isEqualTo(s.company());
        assertThat(sh.getNumber()).matches("DW/\\d{4}/\\d{2}/\\d{4}");
        assertThat(sh.getQuoteId()).isEqualTo(quote);
        assertThat(sh.getStatus()).isEqualTo(ShipmentStatus.AWAITING_READINESS);
        assertThat(sh.getSoloCost()).as("C_solo from the seller's own depot").isPositive();
        shipments.findById(sh.getId()).orElseThrow();
        sh.setStatus(ShipmentStatus.READY_FOR_PLANNING);
        shipments.save(sh);

        assertThat(planning.pool(s.scope(), date)).extracting("number").containsExactly(sh.getNumber());
        CarrierScope platform = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);
        assertThat(planning.pool(platform, date)).extracting("number").doesNotContain(sh.getNumber());
        assertThat(outbox(sh.getOrderId(), "ShipmentsCreated").getFirst().get("tenant_id")).isEqualTo(s.company());
        assertThat(json.tree((String) outbox(sh.getOrderId(), "ShipmentsCreated").getFirst().get("payload"))
                .path("payload").path("carrierCompanyId").asString()).isEqualTo(s.company().toString());
    }

    @Test
    void noQuoteFallsBackToPlatform() {
        Seller s = seller(true);

        ShipmentEn without = create(s, null, null);
        ShipmentEn unknown = create(s, UUID.randomUUID(), null);

        for (ShipmentEn sh : List.of(without, unknown)) {
            assertThat(sh.getCarrierCompanyId()).isEqualTo(CARRIER);
            assertThat(sh.getNumber()).startsWith("DST/");
        }
        assertThat(planning.pool(s.scope(), date)).isEmpty();
    }

    @Test
    void platformQuoteStaysWithPlatform() {
        Seller s = seller(true);

        ShipmentEn sh = create(s, platformQuote(s), "PLATFORM");

        assertThat(sh.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(sh.getNumber()).startsWith("DST/");
    }

    @Test
    void commandModeMismatchQuoteWins() {
        Seller s = seller(true);
        UUID sellerQuote = quote(s, true);
        UUID platformQuote = platformQuote(s);

        ShipmentEn sellerWins = create(s, sellerQuote, "PLATFORM");
        ShipmentEn platformWins = create(s, platformQuote, "SELLER");

        assertThat(sellerWins.getCarrierCompanyId()).isEqualTo(s.company());
        assertThat(sellerWins.getNumber()).startsWith("DW/");
        assertThat(platformWins.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(platformWins.getNumber()).startsWith("DST/");
    }

    @Test
    void sellerModuleOffAtOrderFallsBackToPlatform() {
        Seller s = seller(true);
        UUID quote = quote(s, true);
        entitlements.apply(new EntitlementsPayload(s.company(), 2, "MAGAZYN", List.of(), List.of(), 3, 3, null));

        ShipmentEn sh = create(s, quote, "SELLER");

        assertThat(sh.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(sh.getNumber()).startsWith("DST/");
    }

    @Test
    void foreignSellersQuoteIsNotHonoured() {
        Seller a = seller(true);
        Seller b = seller(true);

        ShipmentEn sh = create(b, quote(a, true), "SELLER");

        assertThat(sh.getCarrierCompanyId()).as("the quote names A, the order is B's").isEqualTo(CARRIER);
    }

    // ------------------------------------------------------------------------------------------- saga

    @Test
    void sagaReachesDeliveredOnPartnerShipment() {
        Seller s = seller(true);
        ShipmentEn sh = create(s, quote(s, true), "SELLER");
        UUID orderId = sh.getOrderId();
        String sscc = "3590" + String.format("%014d", Math.abs(UUID.randomUUID().getMostSignificantBits() % 100_000_000_000_000L));

        inventory.onMessage(envelope("ShipmentReady", Map.of("orderId", orderId.toString(),
                "warehouseId", s.warehouse().toString(), "units", List.of(Map.of("sscc", "00" + sscc, "type", "PALLET",
                        "weightKg", 412.5)))));
        assertThat(shipments.findById(sh.getId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.READY_FOR_PLANNING);

        tx.executeWithoutResult(st -> planning.saveParams(s.scope(), new PlanningDtos.PlanningParams(5, "KRK", List.of("VAN"), true)));
        PlanningDtos.PlanningRun run = tx.execute(st -> planning.start(s.scope(), date, RunTrigger.MANUAL));
        awaitProposed(run.id());
        tx.executeWithoutResult(st -> planning.approve(s.scope(), run.id()));

        ShipmentEn planned = shipments.findById(sh.getId()).orElseThrow();
        assertThat(planned.getStatus()).isEqualTo(ShipmentStatus.PLANNED);
        TripEn trip = trips.findById(planned.getTripId()).orElseThrow();
        assertThat(trip.getCarrierCompanyId()).isEqualTo(s.company());
        assertThat(trip.getStatus()).isEqualTo(TripStatus.APPROVED);
        assertThat(trip.getNumber()).startsWith("TW-");

        SecurityContextHolder.getContext().setAuthentication(
                TestJwts.authentication(s.driverUser(), s.company(), Set.of("FLEET_DRIVER"), Set.of("CARRY")));
        List<TripStopEn> tripStops = stops.findByTripIdOrderBySeq(trip.getId());
        String pickup = tripStops.stream().filter(x -> x.getKind().name().equals("PICKUP")).findFirst().orElseThrow().getId().toString();
        String delivery = tripStops.stream().filter(x -> x.getKind().name().equals("DELIVERY")).findFirst().orElseThrow().getId().toString();
        int n = 0;
        send(s, trip, n++, "TRIP_STARTED", Map.of("odometer", 1000));
        send(s, trip, n++, "HU_SCANNED", Map.of("stopId", pickup, "sscc", sscc));
        send(s, trip, n++, "PICKUP_FINISHED", Map.of("stopId", pickup));
        assertThat(shipments.findById(sh.getId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.PICKED_UP);
        send(s, trip, n++, "STOP_ARRIVED", Map.of("stopId", delivery));
        send(s, trip, n++, "DELIVERED", Map.of("stopId", delivery, "signerName", "Anna Nowak"));
        send(s, trip, n, "TRIP_FINISHED", Map.of("odometer", 1040));

        assertThat(shipments.findById(sh.getId()).orElseThrow().getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(outboxTypes(orderId)).containsSubsequence("ShipmentsCreated", "ShipmentPickedUp", "ShipmentDelivered");
        Map<String, Object> row = outbox(orderId, "ShipmentDelivered").getFirst();
        JsonNode delivered = json.tree((String) row.get("payload")).path("payload");
        assertThat(delivered.path("kind").asString()).isEqualTo("ORDER");
        assertThat(delivered.path("carrierCompanyId").asString()).isEqualTo(s.company().toString());
        assertThat(delivered.path("carrierKind").asString()).isEqualTo("PARTNER");
        assertThat(row.get("tenant_id")).isEqualTo(s.company());
    }

    void send(Seller s, TripEn trip, int n, String type, Map<String, Object> payload) {
        driverService.handle(s.scope(), null, trip.getNumber(),
                new DriverEvent(trip.getNumber() + "-" + n, type, null, payload, null));
    }

    void awaitProposed(String runId) {
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            String status = jdbc.queryForObject("SELECT status FROM planning_runs WHERE id = ?", String.class, Long.valueOf(runId));
            if (!Set.of("QUEUED", "MATRIX", "SOLVING").contains(status)) {
                assertThat(status).isEqualTo("PROPOSED");
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("run " + runId + " did not finish");
    }
}
