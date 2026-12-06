package com.marianciuc.nexifly.inventory.saga;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConsumeStock;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.Line;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReleaseReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Saga participant against the real schema (T-INV-01…06, IT-INV-RACE). Each test uses its own seller. */
class ReservationSagaIT extends IntegrationTestBase {

    static final UUID MASTER = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    ReservationService service;
    @Autowired
    InventoryCommandListener listener;
    @Autowired
    JdbcTemplate jdbc;

    UUID seller;
    UUID warehouse;
    UUID offer;
    UUID batch;

    @BeforeEach
    void freshSeller() {
        seller = UUID.randomUUID();
        warehouse = UUID.randomUUID();
        offer = UUID.randomUUID();
        batch = UUID.randomUUID();
        jdbc.update("INSERT INTO warehouses (id, owner_company_id, code, name) VALUES (?, ?, 'T1', 'Test')", warehouse, seller);
        jdbc.update("""
                INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, net_price, unit_cost, tiers)
                VALUES (?, ?, ?, 'T-SKU', 'ACTIVE', 10.00, 6.00, '[{"minQty":1,"unitPrice":10.00}]')""", offer, MASTER, seller);
        jdbc.update("""
                INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, received_at, received, on_hand, unit_cost)
                VALUES (?, ?, ?, ?, 'TB-1', now(), 100, 100, 6.00)""", batch, seller, offer, warehouse);
    }

    ReserveStock reserve(UUID orderId, int qty) {
        return new ReserveStock(orderId, "ZAM/T/" + orderId, seller, BALTYK, List.of(new Line(offer, null, "T-SKU", qty)),
                null, Instant.now().plusSeconds(3600), List.of());
    }

    int reserved() {
        return jdbc.queryForObject("SELECT reserved FROM batches WHERE id = ?", Integer.class, batch);
    }

    int onHand() {
        return jdbc.queryForObject("SELECT on_hand FROM batches WHERE id = ?", Integer.class, batch);
    }

    List<String> events(UUID orderId) {
        return jdbc.queryForList("SELECT event_type FROM outbox_events WHERE aggregate_id = ? ORDER BY seq", String.class, orderId);
    }

    @Test
    void reserveIsIdempotentPerOrderAndPublishesAllocations() {
        UUID orderId = UUID.randomUUID();
        service.reserve(reserve(orderId, 30));
        service.reserve(reserve(orderId, 30));
        assertThat(reserved()).isEqualTo(30);
        assertThat(events(orderId)).containsExactly("StockReserved", "StockReserved");
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? ORDER BY seq LIMIT 1",
                String.class, orderId);
        assertThat(payload.replace(" ", "")).contains("\"warehouseId\":\"" + warehouse)
                .contains("\"offerId\":\"" + offer).contains("\"batchNumber\":\"TB-1\"").contains("\"allocations\"");
    }

    @Test
    void shortageReservesNothingAndFails() {
        UUID orderId = UUID.randomUUID();
        service.reserve(reserve(orderId, 101));
        assertThat(reserved()).isZero();
        assertThat(events(orderId)).containsExactly("StockReservationFailed");
    }

    @Test
    void releaseReturnsStockAndConsumeIsIdempotentPerShipment() {
        UUID o1 = UUID.randomUUID();
        service.reserve(reserve(o1, 20));
        service.release(new ReleaseReservation(o1, null, "BUYER_CANCEL"));
        assertThat(reserved()).isZero();
        assertThat(events(o1)).containsExactly("StockReserved", "StockReservationReleased");

        UUID o2 = UUID.randomUUID();
        service.reserve(reserve(o2, 40));
        UUID resId = jdbc.queryForObject("SELECT id FROM reservations WHERE order_id = ?", UUID.class, o2);
        service.confirm(new SagaCommands.ConfirmReservation(o2, resId));
        UUID shipment = UUID.randomUUID();
        service.consume(new ConsumeStock(o2, resId, shipment, warehouse, BALTYK, List.of()));
        service.consume(new ConsumeStock(o2, resId, shipment, warehouse, BALTYK, List.of()));
        assertThat(onHand()).isEqualTo(60);
        assertThat(reserved()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM reservations WHERE id = ?", String.class, resId)).isEqualTo("CONSUMED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batch_movements WHERE order_id = ? AND document_type = 'WZ'",
                Integer.class, o2)).isEqualTo(1);
        assertThat(events(o2)).containsExactly("StockReserved", "StockConsumed");
        // movements carry the batch landed cost (note 35 §11, additive)
        String consumed = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = 'StockConsumed'", String.class, o2);
        assertThat(consumed.replace(" ", "")).contains("\"unitCostNet\":\"6.00\"").contains("\"batchNumber\":\"TB-1\"");
    }

    /**
     * WS-0: a shipment's WZ is a system document — counted, never blocked by the plan. A START seller (no
     * entitlements row = START defaults, 50 documents a month) already at 50 still ships, and the counter becomes 51.
     */
    @Test
    void shipmentWz_ofStartSellerAtTheDocumentLimit_isCountedNotBlocked() {
        String period = java.time.YearMonth.now(com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE).toString();
        jdbc.update("INSERT INTO plan_usage (company_id, period, documents) VALUES (?, ?, 50)", seller, period);
        UUID orderId = UUID.randomUUID();
        service.reserve(reserve(orderId, 10));
        UUID resId = jdbc.queryForObject("SELECT id FROM reservations WHERE order_id = ?", UUID.class, orderId);
        service.confirm(new SagaCommands.ConfirmReservation(orderId, resId));

        service.consume(new ConsumeStock(orderId, resId, UUID.randomUUID(), warehouse, BALTYK, List.of()));

        assertThat(onHand()).isEqualTo(90);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batch_movements WHERE order_id = ? AND document_type = 'WZ'",
                Integer.class, orderId)).isEqualTo(1);
        assertThat(events(orderId)).containsExactly("StockReserved", "StockConsumed");
        assertThat(jdbc.queryForObject("SELECT documents FROM plan_usage WHERE company_id = ? AND period = ?",
                Integer.class, seller, period)).isEqualTo(51);
    }

    @Test
    void expiryJobReleasesSoftReservation() {
        UUID orderId = UUID.randomUUID();
        service.reserve(new ReserveStock(orderId, null, seller, BALTYK, List.of(new Line(offer, null, "T-SKU", 10)),
                null, Instant.now().minusSeconds(5), null));
        assertThat(service.expireDue(1000)).isGreaterThanOrEqualTo(1);
        assertThat(reserved()).isZero();
        assertThat(events(orderId)).containsExactly("StockReserved", "StockReservationExpired");
    }

    @Test
    void listenerDispatchesByEventTypeAndDedupesEventId() {
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        String msg = """
                {"eventId":"%s","eventType":"ReserveStock","eventVersion":1,"aggregateId":"%s","payload":
                 {"orderId":"%s","orderNumber":"ZAM/1","sellerCompanyId":"%s","buyerCompanyId":"%s",
                  "lines":[{"offerId":"%s","qty":5}],"expiresAt":"2099-01-01T00:00:00Z"}}
                """.formatted(eventId, orderId, orderId, seller, BALTYK, offer);
        listener.onMessage(msg);
        listener.onMessage(msg);
        listener.onMessage("{\"eventId\":\"" + UUID.randomUUID() + "\",\"eventType\":\"Whatever\",\"payload\":{\"items\":[1]}}");
        assertThat(reserved()).isEqualTo(5);
        assertThat(events(orderId)).containsExactly("StockReserved");
    }

    /** IT-INV-RACE: 60 parallel reservations of 2 units on 100 → exactly 100 reserved, 50 succeed. */
    @Test
    void parallelReservationsNeverOversell() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(12);
        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            tasks.add(() -> {
                UUID orderId = UUID.randomUUID();
                service.reserve(reserve(orderId, 2));
                return orderId;
            });
        }
        List<UUID> orders = new ArrayList<>();
        for (Future<UUID> f : pool.invokeAll(tasks)) {
            orders.add(f.get());
        }
        pool.shutdown();
        assertThat(reserved()).isEqualTo(100);
        long ok = orders.stream().filter(o -> events(o).contains("StockReserved")).count();
        long failed = orders.stream().filter(o -> events(o).contains("StockReservationFailed")).count();
        assertThat(ok).isEqualTo(50);
        assertThat(failed).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(qty),0) FROM reservation_lines WHERE batch_id = ?",
                Integer.class, batch)).isEqualTo(100);
    }
}
