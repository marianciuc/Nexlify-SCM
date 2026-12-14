package com.marianciuc.nexifly.inventory.saga;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConfirmReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConsumeStock;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.GeoPoint;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.PickedQty;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.PreferredAllocation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReleaseReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saga participant branches on the real schema (vault note 09 §4, note 16 T-INV-01…08 "резервы": nearest warehouse,
 * preferred allocation from sourcing (note 39), invalid lines, idempotent resends, consume after release, partial
 * picks, StockLevelLow hysteresis). Locking and {@code ON CONFLICT} idempotency need PostgreSQL, hence an IT.
 * Each test uses its own seller with warehouses A (Warszawa), B (Kraków) and Z (no coordinates).
 */
class ReservationScenariosIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final GeoPoint KRAKOW = new GeoPoint(50.05, 19.95);

    @Autowired
    ReservationService service;
    @Autowired
    JdbcTemplate jdbc;

    UUID seller;
    UUID whA;
    UUID whB;
    UUID whZ;
    UUID offer;

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        whA = warehouse("A", 52.23, 21.01);
        whB = warehouse("B", 50.06, 19.94);
        whZ = warehouse("Z", null, null);
        offer = offer(seller, "ACTIVE");
    }

    UUID warehouse(String code, Double lat, Double lng) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name, lat, lng) VALUES (?, ?, ?, ?, ?, ?)",
                id, seller, code, "WH " + code, lat, lng);
        return id;
    }

    UUID offer(UUID owner, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, ?, ?, 10.00, 6.00, '[{"minQty":1,"unitPrice":10.00}]')""",
                id, MASTER, owner, "SKU-" + id.toString().substring(0, 8), status);
        return id;
    }

    UUID batch(UUID warehouse, int qty) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received,
                                     on_hand, unit_cost, expires_at)
                VALUES (?, ?, ?, ?, ?, now(), ?, ?, 6.50, ?)""", id, seller, offer, warehouse,
                "B-" + id.toString().substring(0, 6), qty, qty, java.sql.Date.valueOf(LocalDate.now().plusDays(90)));
        return id;
    }

    ReserveStock cmd(UUID orderId, List<Line> lines, GeoPoint dropOff, Instant expiresAt,
                     List<PreferredAllocation> preferred) {
        return new ReserveStock(orderId, "ZAM/S/" + orderId, seller, BALTYK, lines, dropOff, expiresAt, preferred);
    }

    ReserveStock cmd(UUID orderId, int qty, GeoPoint dropOff, List<PreferredAllocation> preferred) {
        return cmd(orderId, List.of(new Line(offer, null, "SKU", qty)), dropOff, Instant.now().plusSeconds(3600),
                preferred);
    }

    List<String> events(UUID aggregateId) {
        return jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ? ORDER BY seq",
                String.class, aggregateId);
    }

    JsonNode lastPayload(UUID aggregateId, String type) {
        String raw = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = ? ORDER BY seq DESC LIMIT 1", String.class, aggregateId, type);
        JsonNode node = JSON.readTree(raw);
        return node.has("payload") ? node.path("payload") : node;
    }

    UUID reservationId(UUID orderId) {
        return jdbc.queryForObject("SELECT id FROM reservations WHERE order_id = ?", UUID.class, orderId);
    }

    String reservationStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status FROM reservations WHERE order_id = ?", String.class, orderId);
    }

    Map<UUID, Integer> reservedByWarehouse(UUID orderId) {
        Map<UUID, Integer> out = new java.util.HashMap<>();
        jdbc.query("SELECT l.warehouse_id, l.qty FROM reservation_lines l JOIN reservations r ON r.id = l.reservation_id "
                + "WHERE r.order_id = ?", rs -> {
            out.merge(rs.getObject(1, UUID.class), rs.getInt(2), Integer::sum);
        }, orderId);
        return out;
    }

    int column(String col, UUID batch) {
        return jdbc.queryForObject("SELECT " + col + " FROM batches WHERE id = ?", Integer.class, batch);
    }

    // ------------------------------------------------------------------------------------- warehouse choice

    @Test
    @DisplayName("drop-off given: the nearest warehouse wins over code order; no-coordinate warehouses go last")
    void nearestWarehouseToDropOff() {
        batch(whA, 50);
        UUID inB = batch(whB, 50);
        batch(whZ, 50);
        UUID orderId = UUID.randomUUID();

        service.reserve(cmd(orderId, 10, KRAKOW, List.of()));

        assertThat(reservedByWarehouse(orderId)).containsExactly(Map.entry(whB, 10));
        assertThat(column("reserved", inB)).isEqualTo(10);
    }

    @Test
    @DisplayName("no usable drop-off: warehouses in code order (A before B)")
    void codeOrderWithoutCoordinates() {
        batch(whA, 50);
        batch(whB, 50);
        UUID o1 = UUID.randomUUID();
        service.reserve(cmd(o1, 10, null, null));
        assertThat(reservedByWarehouse(o1)).containsOnlyKeys(whA);

        UUID o2 = UUID.randomUUID();
        service.reserve(cmd(o2, 10, new GeoPoint(50.05, null), null));
        assertThat(reservedByWarehouse(o2)).containsOnlyKeys(whA);
    }

    @Test
    @DisplayName("note 39: a fully satisfiable preferredAllocation is honoured even when it splits the order")
    void preferredAllocationIsHonoured() {
        batch(whA, 50);
        batch(whB, 50);
        UUID orderId = UUID.randomUUID();

        service.reserve(cmd(orderId, 10, null, List.of(new PreferredAllocation(whA, offer, 4),
                new PreferredAllocation(whB, offer, 6))));

        assertThat(reservedByWarehouse(orderId)).containsOnly(Map.entry(whA, 4), Map.entry(whB, 6));
        assertThat(events(orderId)).containsExactly("StockReserved");
    }

    @Test
    @DisplayName("unusable preferredAllocation → ADR-012 fallback (single nearest warehouse)")
    void unusablePreferredAllocationFallsBack() {
        batch(whA, 100); // six orders of 10 below
        batch(whB, 5);
        UUID otherOffer = offer(seller, "ACTIVE");
        List<List<PreferredAllocation>> unusable = List.of(
                List.of(new PreferredAllocation(UUID.randomUUID(), offer, 10)),     // not a seller warehouse
                List.of(new PreferredAllocation(whB, offer, null)),                 // no qty
                List.of(new PreferredAllocation(whB, offer, 0)),                    // non-positive qty
                List.of(new PreferredAllocation(whB, otherOffer, 10)),              // offer not ordered
                List.of(new PreferredAllocation(whB, offer, 10)),                   // B cannot cover 10
                List.of(new PreferredAllocation(whA, offer, 4)));                   // covers only part
        for (List<PreferredAllocation> preferred : unusable) {
            UUID orderId = UUID.randomUUID();
            service.reserve(cmd(orderId, 10, null, preferred));
            assertThat(reservedByWarehouse(orderId)).as("%s", preferred).containsExactly(Map.entry(whA, 10));
        }
    }

    // ------------------------------------------------------------------------------------- failures

    @Test
    @DisplayName("F1: inactive, foreign or unknown offers and non-positive qty → StockReservationFailed{OFFER_UNAVAILABLE}")
    void invalidLinesFail() {
        batch(whA, 50);
        UUID paused = offer(seller, "PAUSED");
        UUID foreign = offer(UUID.randomUUID(), "ACTIVE");
        UUID orderId = UUID.randomUUID();

        service.reserve(cmd(orderId, List.of(new Line(paused, null, "P", 1), new Line(null, foreign, "F", 1),
                new Line(offer, null, "Z", 0), new Line(offer, null, "N", null), new Line(offer, null, "OK", 1),
                new Line(null, null, "X", 1)), null, null, null));

        assertThat(events(orderId)).containsExactly("StockReservationFailed");
        JsonNode p = lastPayload(orderId, "StockReservationFailed");
        assertThat(p.path("reason").asString()).isEqualTo("OFFER_UNAVAILABLE");
        assertThat(p.path("missing")).hasSize(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reservations WHERE order_id = ?", Integer.class, orderId))
                .isZero();
    }

    @Test
    void emptyOrMissingLinesFailWithNoLines() {
        UUID o1 = UUID.randomUUID();
        service.reserve(cmd(o1, List.of(), null, null, null));
        UUID o2 = UUID.randomUUID();
        service.reserve(cmd(o2, null, null, null, null));
        assertThat(lastPayload(o1, "StockReservationFailed").path("reason").asString()).isEqualTo("NO_LINES");
        assertThat(lastPayload(o2, "StockReservationFailed").path("reason").asString()).isEqualTo("NO_LINES");
    }

    @Test
    @DisplayName("shortage reports requested vs available per offer (INSUFFICIENT_STOCK)")
    void shortageReportsAvailability() {
        batch(whA, 3);
        batch(whB, 4);
        UUID orderId = UUID.randomUUID();
        service.reserve(cmd(orderId, 10, null, null));
        JsonNode m = lastPayload(orderId, "StockReservationFailed").path("missing").get(0);
        assertThat(m.path("requested").asInt()).isEqualTo(10);
        assertThat(m.path("available").asInt()).isEqualTo(7);
        assertThat(lastPayload(orderId, "StockReservationFailed").path("reason").asString())
                .isEqualTo("INSUFFICIENT_STOCK");
    }

    // ------------------------------------------------------------------------------------- idempotent resends

    @Test
    @DisplayName("resend of ReserveStock after release answers Released again; after consume answers Reserved")
    void resendAnswersWithTheCurrentOutcome() {
        batch(whA, 50);
        UUID released = UUID.randomUUID();
        service.reserve(cmd(released, 5, null, null));
        service.release(new ReleaseReservation(released, null, null));
        service.reserve(cmd(released, 5, null, null));
        assertThat(events(released)).containsExactly("StockReserved", "StockReservationReleased",
                "StockReservationReleased");
        assertThat(lastPayload(released, "StockReservationReleased").path("reason").asString())
                .isEqualTo("UNSPECIFIED");

        UUID consumed = UUID.randomUUID();
        service.reserve(cmd(consumed, 5, null, null));
        service.consume(new ConsumeStock(consumed, null, UUID.randomUUID(), null, null, null));
        assertThat(reservationStatus(consumed)).isEqualTo("CONSUMED");
        service.reserve(cmd(consumed, 5, null, null));
        assertThat(events(consumed)).containsExactly("StockReserved", "StockConsumed", "StockReserved");
    }

    @Test
    @DisplayName("default TTL when ReserveStock has no expiresAt")
    void defaultTtl() {
        batch(whA, 50);
        UUID orderId = UUID.randomUUID();
        Instant before = Instant.now();
        service.reserve(cmd(orderId, List.of(new Line(offer, null, "SKU", 1)), null, null, null));
        Instant expires = jdbc.queryForObject("SELECT expires_at FROM reservations WHERE order_id = ?",
                java.sql.Timestamp.class, orderId).toInstant();
        assertThat(expires).isAfter(before.plus(Duration.ofMinutes(1)));
    }

    // ------------------------------------------------------------------------------------- confirm / release

    @Test
    @DisplayName("confirm/release are no-ops outside their state, for foreign ids and without any id")
    void commandsOutsideTheirStateAreNoOps() {
        batch(whA, 50);
        UUID orderId = UUID.randomUUID();
        service.reserve(cmd(orderId, 5, null, null));
        UUID res = reservationId(orderId);

        service.confirm(new ConfirmReservation(UUID.randomUUID(), res)); // reservation of another order
        assertThat(reservationStatus(orderId)).isEqualTo("ACTIVE");
        service.confirm(new ConfirmReservation(null, null));
        service.release(new ReleaseReservation(null, UUID.randomUUID(), "X"));
        assertThat(reservationStatus(orderId)).isEqualTo("ACTIVE");

        service.confirm(new ConfirmReservation(null, res));
        assertThat(reservationStatus(orderId)).isEqualTo("CONFIRMED");
        service.confirm(new ConfirmReservation(orderId, res)); // already CONFIRMED
        assertThat(reservationStatus(orderId)).isEqualTo("CONFIRMED");

        service.release(new ReleaseReservation(orderId, res, "BUYER"));
        service.release(new ReleaseReservation(orderId, null, "BUYER")); // already released → skipped
        assertThat(events(orderId)).containsExactly("StockReserved", "StockReservationReleased");
    }

    // ------------------------------------------------------------------------------------- consume

    @Test
    @DisplayName("T-INV consume after release (F8, note 09 §4): on_hand drops, reserved untouched, flagged")
    void consumeAfterRelease() {
        UUID b = batch(whA, 50);
        UUID orderId = UUID.randomUUID();
        service.reserve(cmd(orderId, 8, null, null));
        service.release(new ReleaseReservation(orderId, null, "ORDER_CANCELLED"));
        assertThat(column("reserved", b)).isZero();

        service.consume(new ConsumeStock(orderId, null, UUID.randomUUID(), whA, null, null));

        assertThat(column("on_hand", b)).isEqualTo(42);
        assertThat(column("reserved", b)).isZero();
        assertThat(reservationStatus(orderId)).isEqualTo("RELEASED");
        JsonNode p = lastPayload(orderId, "StockConsumed");
        assertThat(p.path("consumedAfterRelease").asBoolean()).isTrue();
        assertThat(p.path("movements").get(0).path("unitCostNet").asString()).isEqualTo("6.50");
        assertThat(jdbc.queryForObject("SELECT target FROM batch_movements WHERE order_id = ?", String.class, orderId))
                .isEqualTo("Wydanie po zwolnieniu rezerwacji");
    }

    @Test
    @DisplayName("partial pickedQty consumes only what was picked; the reservation is CONSUMED after the rest")
    void partialPickThenRest() {
        UUID b = batch(whA, 50);
        UUID orderId = UUID.randomUUID();
        service.reserve(cmd(orderId, 10, null, null));
        UUID res = reservationId(orderId);

        service.consume(new ConsumeStock(orderId, res, UUID.randomUUID(), null, UUID.randomUUID(),
                List.of(new PickedQty(offer, 4), new PickedQty(null, 3), new PickedQty(offer, null))));
        assertThat(column("on_hand", b)).isEqualTo(46);
        assertThat(column("reserved", b)).isEqualTo(6);
        assertThat(reservationStatus(orderId)).isEqualTo("ACTIVE");

        service.consume(new ConsumeStock(orderId, res, UUID.randomUUID(), whB, null, null)); // other warehouse
        assertThat(column("on_hand", b)).isEqualTo(46);

        service.consume(new ConsumeStock(orderId, res, null, whA, null, List.of())); // no shipment id
        assertThat(column("on_hand", b)).isEqualTo(40);
        assertThat(column("reserved", b)).isZero();
        assertThat(reservationStatus(orderId)).isEqualTo("CONSUMED");
    }

    // ------------------------------------------------------------------------------------- StockLevelLow

    @Test
    @DisplayName("StockLevelLow once below the reorder point, re-armed when stock is back (hysteresis)")
    void stockLevelLowHysteresis() {
        batch(whA, 100);
        UUID quiet = offer(seller, "ACTIVE");
        jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point) VALUES (?, ?, ?, 95)",
                UUID.randomUUID(), offer, whA);
        jdbc.update("INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point) VALUES (?, ?, ?, 0)",
                UUID.randomUUID(), quiet, whA);

        UUID o1 = UUID.randomUUID();
        service.reserve(cmd(o1, 10, null, null));
        assertThat(events(offer)).containsExactly("StockLevelLow");
        JsonNode low = lastPayload(offer, "StockLevelLow");
        assertThat(low.path("available").asInt()).isEqualTo(90);
        assertThat(low.path("reorderPoint").asInt()).isEqualTo(95);
        assertThat(low.path("offerId").asString()).isEqualTo(offer.toString());
        assertThat(jdbc.queryForObject("SELECT aggregate_type FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'StockLevelLow' ORDER BY seq DESC LIMIT 1", String.class, offer)).isEqualTo("Offer");

        UUID o2 = UUID.randomUUID();
        service.reserve(cmd(o2, 1, null, null));
        assertThat(events(offer)).hasSize(1); // already notified

        service.release(new ReleaseReservation(o1, null, "X"));
        service.release(new ReleaseReservation(o2, null, "X"));
        UUID o3 = UUID.randomUUID();
        service.reserve(cmd(o3, 2, null, null)); // 98 available ≥ 95 → re-armed
        assertThat(jdbc.queryForObject("SELECT low_notified FROM stock_levels WHERE offer_id = ?", Boolean.class, offer))
                .isFalse();
        assertThat(events(offer)).hasSize(1);
    }
}
