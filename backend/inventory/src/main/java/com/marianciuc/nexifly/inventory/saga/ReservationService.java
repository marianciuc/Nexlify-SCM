package com.marianciuc.nexifly.inventory.saga;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferStatus;
import com.marianciuc.nexifly.inventory.common.DocumentNumbering;
import com.marianciuc.nexifly.inventory.config.InventoryProperties;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConfirmReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ConsumeStock;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReleaseReservation;
import com.marianciuc.nexifly.inventory.saga.SagaCommands.ReserveStock;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Reservation;
import com.marianciuc.nexifly.inventory.stock.ReservationLine;
import com.marianciuc.nexifly.inventory.stock.ReservationLineRepository;
import com.marianciuc.nexifly.inventory.stock.ReservationRepository;
import com.marianciuc.nexifly.inventory.stock.StockLevelSetting;
import com.marianciuc.nexifly.inventory.stock.StockLevelSettingRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saga participant (vault 09 §4, WP-06): reservations of one order at one seller. Race safety without Redisson:
 * all batch rows of the ordered offers are locked with {@code SELECT … FOR UPDATE} in id order inside one
 * READ COMMITTED transaction, so concurrent reservations serialize per offer and never deadlock. Replies go to
 * {@code inventory-events} through the outbox in the same transaction.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
    static final String AGGREGATE = "Order";
    static final String OFFER_AGGREGATE = "Offer";

    private final ReservationRepository reservations;
    private final ReservationLineRepository lines;
    private final BatchRepository batches;
    private final BatchMovementRepository movements;
    private final OfferRepository offers;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final StockLevelSettingRepository settings;
    private final DocumentNumbering numbering;
    private final OutboxWriter outbox;
    private final InventoryProperties props;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReservationService(ReservationRepository reservations, ReservationLineRepository lines,
                              BatchRepository batches, BatchMovementRepository movements, OfferRepository offers,
                              ProductRepository products,
                              WarehouseRepository warehouses, StockLevelSettingRepository settings,
                              DocumentNumbering numbering, OutboxWriter outbox, InventoryProperties props,
                              JdbcTemplate jdbc, Clock clock) {
        this.reservations = reservations;
        this.lines = lines;
        this.batches = batches;
        this.movements = movements;
        this.offers = offers;
        this.products = products;
        this.warehouses = warehouses;
        this.settings = settings;
        this.numbering = numbering;
        this.outbox = outbox;
        this.props = props;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ reserve

    @Transactional
    public void reserve(ReserveStock cmd) {
        Objects.requireNonNull(cmd.orderId(), "orderId");
        Objects.requireNonNull(cmd.sellerCompanyId(), "sellerCompanyId");
        var existing = reservations.findByOrderIdAndSellerCompanyId(cmd.orderId(), cmd.sellerCompanyId());
        if (existing.isPresent()) {
            // Natural idempotency by orderId: a resend gets the original answer, never a second reservation.
            Reservation r = existing.get();
            if (r.holdsStock() || r.getStatus() == Reservation.Status.CONSUMED) {
                publishReserved(r, lines.findByReservationId(r.getId()));
            } else {
                publish(r.getOrderId(), r.getSellerCompanyId(), "StockReservationReleased", mapOf(
                        "orderId", r.getOrderId(), "reservationId", r.getId(), "reason", r.getReleaseReason()));
            }
            return;
        }
        List<SagaCommands.Line> cmdLines = cmd.lines() == null ? List.of() : cmd.lines();
        Map<UUID, Offer> offerMap = offers.findAllById(cmdLines.stream().map(SagaCommands.Line::effectiveOfferId)
                        .filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .filter(o -> o.getSellerCompanyId().equals(cmd.sellerCompanyId()))
                .collect(Collectors.toMap(Offer::getId, Function.identity()));

        // the stock policy (batch policy, minimum shelf days) belongs to the product; the offer only gates the sale
        Map<UUID, Product> cards = products.findAllById(offerMap.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        List<Map<String, Object>> invalid = new ArrayList<>();
        List<Allocator.Demand> demands = new ArrayList<>();
        for (SagaCommands.Line l : cmdLines) {
            Offer o = offerMap.get(l.effectiveOfferId());
            int qty = l.qty() == null ? 0 : l.qty();
            Product card = o == null ? null : cards.get(o.getId());
            if (o == null || card == null || o.getStatus() != OfferStatus.ACTIVE || qty <= 0) {
                invalid.add(missing(l.effectiveOfferId(), l.sku(), qty, 0));
            } else {
                demands.add(new Allocator.Demand(o.getId(), qty, card.getBatchPolicy(), card.getMinShelfDays()));
            }
        }
        if (cmdLines.isEmpty() || !invalid.isEmpty()) {
            fail(cmd, invalid, cmdLines.isEmpty() ? "NO_LINES" : "OFFER_UNAVAILABLE");
            return;
        }

        List<Batch> locked = batches.lockByOfferIds(new TreeSet<>(offerMap.keySet()));
        List<UUID> whOrder = warehouseOrder(cmd);
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        Allocator.Result result = preferred(cmd, demands, locked, whOrder, today);
        if (result == null) {
            result = Allocator.allocate(demands, locked, whOrder, today);
        }
        if (!result.ok()) {
            Map<UUID, Integer> requested = demands.stream()
                    .collect(Collectors.toMap(Allocator.Demand::offerId, Allocator.Demand::qty, Integer::sum));
            List<Map<String, Object>> missing = new ArrayList<>();
            result.missing().forEach((offerId, available) ->
                    missing.add(missing(offerId, offerMap.get(offerId).getSku(), requested.get(offerId), available)));
            fail(cmd, missing, "INSUFFICIENT_STOCK");
            return;
        }

        Instant now = clock.instant();
        Reservation r = new Reservation();
        r.setId(UUID.randomUUID());
        r.setOrderId(cmd.orderId());
        r.setOrderNumber(cmd.orderNumber());
        r.setBuyerCompanyId(cmd.buyerCompanyId());
        r.setSellerCompanyId(cmd.sellerCompanyId());
        r.setStatus(Reservation.Status.ACTIVE);
        r.setExpiresAt(cmd.expiresAt() != null ? cmd.expiresAt() : now.plus(props.reservation().defaultTtl()));
        r.setCreatedAt(now);
        r.setUpdatedAt(now);
        reservations.save(r);

        Map<UUID, ReservationLine> byBatch = new LinkedHashMap<>();
        for (Allocator.Pick p : result.picks()) {
            p.batch().setReserved(p.batch().getReserved() + p.qty());
            ReservationLine line = byBatch.computeIfAbsent(p.batch().getId(), id -> {
                ReservationLine nl = new ReservationLine();
                nl.setReservationId(r.getId());
                nl.setOfferId(p.offerId());
                nl.setBatchId(id);
                nl.setWarehouseId(p.batch().getWarehouseId());
                return nl;
            });
            line.setQty(line.getQty() + p.qty());
        }
        batches.saveAll(result.picks().stream().map(Allocator.Pick::batch).distinct().toList());
        lines.saveAll(byBatch.values());
        publishReserved(r, new ArrayList<>(byBatch.values()));
        checkLow(cmd.sellerCompanyId(), byBatch.values().stream()
                .map(l -> Map.entry(l.getOfferId(), l.getWarehouseId())).collect(Collectors.toSet()));
    }

    /** Honors {@code preferredAllocation} (sourcing, note 39) when it is fully satisfiable; else null. */
    private Allocator.Result preferred(ReserveStock cmd, List<Allocator.Demand> demands, List<Batch> locked,
                                       List<UUID> whOrder, LocalDate today) {
        if (cmd.preferredAllocation() == null || cmd.preferredAllocation().isEmpty()) {
            return null;
        }
        Map<UUID, Allocator.Demand> byOffer = demands.stream()
                .collect(Collectors.toMap(Allocator.Demand::offerId, Function.identity(), (a, b) -> a));
        List<Allocator.Pick> picks = new ArrayList<>();
        Map<UUID, Integer> covered = new HashMap<>();
        for (SagaCommands.PreferredAllocation pa : cmd.preferredAllocation()) {
            Allocator.Demand d = byOffer.get(pa.offerId());
            if (d == null || pa.qty() == null || pa.qty() <= 0 || !whOrder.contains(pa.warehouseId())) {
                return null;
            }
            List<Batch> scoped = locked.stream().filter(b -> b.getWarehouseId().equals(pa.warehouseId())).toList();
            Allocator.Result part = Allocator.allocate(
                    List.of(new Allocator.Demand(d.offerId(), pa.qty(), d.policy(), d.minShelfDays())),
                    scoped, List.of(pa.warehouseId()), today);
            if (!part.ok()) {
                return null;
            }
            picks.addAll(part.picks());
            covered.merge(d.offerId(), pa.qty(), Integer::sum);
        }
        boolean exact = demands.stream().allMatch(d -> covered.getOrDefault(d.offerId(), 0) == d.qty());
        return exact ? new Allocator.Result(picks, Map.of()) : null;
    }

    /** Seller's active warehouses, nearest to the drop-off first (code order without coordinates). */
    private List<UUID> warehouseOrder(ReserveStock cmd) {
        List<Warehouse> whs = new ArrayList<>(warehouses.findByOwnerCompanyIdAndActiveTrue(cmd.sellerCompanyId()));
        Comparator<Warehouse> order = Comparator.comparing(Warehouse::getCode);
        if (cmd.dropOff() != null && cmd.dropOff().lat() != null && cmd.dropOff().lon() != null) {
            double lat = cmd.dropOff().lat();
            double lon = cmd.dropOff().lon();
            order = Comparator.comparingDouble((Warehouse w) -> w.getLat() == null || w.getLng() == null
                    ? Double.MAX_VALUE
                    : Allocator.haversineKm(lat, lon, w.getLat().doubleValue(), w.getLng().doubleValue()))
                    .thenComparing(Warehouse::getCode);
        }
        whs.sort(order);
        return whs.stream().map(Warehouse::getId).toList();
    }

    private void fail(ReserveStock cmd, List<Map<String, Object>> missing, String reason) {
        log.info("Reservation failed for order {} ({}): {}", cmd.orderId(), reason, missing);
        publish(cmd.orderId(), cmd.sellerCompanyId(), "StockReservationFailed",
                mapOf("orderId", cmd.orderId(), "sellerCompanyId", cmd.sellerCompanyId(), "missing", missing,
                        "reason", reason));
    }

    private static Map<String, Object> missing(UUID offerId, String sku, int requested, int available) {
        return mapOf("offerId", offerId, "productId", offerId, "sku", sku, "requested", requested, "available", available);
    }

    private void publishReserved(Reservation r, List<ReservationLine> resLines) {
        Map<UUID, Batch> batchMap = batches.findAllById(resLines.stream().map(ReservationLine::getBatchId).toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<UUID, Offer> offerMap = offers.findAllById(resLines.stream().map(ReservationLine::getOfferId).toList())
                .stream().collect(Collectors.toMap(Offer::getId, Function.identity()));
        List<Map<String, Object>> allocations = resLines.stream().map(l -> {
            Batch b = batchMap.get(l.getBatchId());
            Offer o = offerMap.get(l.getOfferId());
            return mapOf("warehouseId", l.getWarehouseId(), "offerId", l.getOfferId(),
                    "productId", o == null ? null : o.getMasterProductId(), "batchNumber", b == null ? null : b.getBatchNo(),
                    "qty", l.getQty(), "expiryDate", b == null || b.getExpiresAt() == null ? null : b.getExpiresAt().toString());
        }).toList();
        publish(r.getOrderId(), r.getSellerCompanyId(), "StockReserved", mapOf("orderId", r.getOrderId(),
                "reservationId", r.getId(), "sellerCompanyId", r.getSellerCompanyId(),
                "expiresAt", r.getExpiresAt(), "allocations", allocations));
    }

    // ------------------------------------------------------------------------------------------------ confirm

    /** Soft → hard (order paid): the reservation never expires afterwards. No-op unless ACTIVE. */
    @Transactional
    public void confirm(ConfirmReservation cmd) {
        target(cmd.orderId(), cmd.reservationId()).forEach(r -> {
            if (r.getStatus() == Reservation.Status.ACTIVE) {
                r.setStatus(Reservation.Status.CONFIRMED);
                r.setExpiresAt(null);
                r.setUpdatedAt(clock.instant());
                reservations.save(r);
            }
        });
    }

    // ------------------------------------------------------------------------------------------------ consume

    /** Stock physically left with a shipment: on_hand and reserved go down, WZ movement per batch. */
    @Transactional
    public void consume(ConsumeStock cmd) {
        for (Reservation r : target(cmd.orderId(), cmd.reservationId())) {
            if (cmd.shipmentId() != null && jdbc.update("""
                    INSERT INTO reservation_consumptions (shipment_id, reservation_id, consumed_at) VALUES (?, ?, ?)
                    ON CONFLICT DO NOTHING""", cmd.shipmentId(), r.getId(), java.sql.Timestamp.from(clock.instant())) == 0) {
                continue; // this shipment was already consumed (natural idempotency key = shipmentId)
            }
            boolean released = !r.holdsStock();
            List<ReservationLine> scope = lines.findByReservationId(r.getId()).stream()
                    .filter(l -> cmd.warehouseId() == null || l.getWarehouseId().equals(cmd.warehouseId()))
                    .filter(l -> released || l.open() > 0)
                    .toList();
            Map<UUID, Integer> picked = cmd.pickedQty() == null || cmd.pickedQty().isEmpty() ? null
                    : cmd.pickedQty().stream().filter(p -> p.offerId() != null && p.qty() != null)
                    .collect(Collectors.toMap(SagaCommands.PickedQty::offerId, SagaCommands.PickedQty::qty, Integer::sum));
            Map<UUID, Batch> locked = batches.lockByIds(new TreeSet<>(scope.stream().map(ReservationLine::getBatchId).toList()))
                    .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
            planUsage.countSystemDocument(r.getSellerCompanyId());
            String wz = numbering.next(r.getSellerCompanyId(), "WZ");
            Instant now = clock.instant();
            BigDecimal cogs = BigDecimal.ZERO;
            List<Map<String, Object>> moved = new ArrayList<>();
            for (ReservationLine l : scope) {
                Batch b = locked.get(l.getBatchId());
                int want = released ? l.getQty() - l.getConsumedQty() : l.open();
                if (picked != null) {
                    int left = picked.getOrDefault(l.getOfferId(), 0);
                    want = Math.min(want, left);
                    picked.put(l.getOfferId(), left - want);
                }
                want = Math.min(want, b.getOnHand());
                if (want <= 0) {
                    continue;
                }
                if (!released) {
                    b.setReserved(Math.max(0, b.getReserved() - want));
                }
                b.setOnHand(b.getOnHand() - want);
                b.setBlocked(Math.min(b.getBlocked(), b.getOnHand() - b.getReserved()));
                b.refreshStatus();
                l.setConsumedQty(l.getConsumedQty() + want);
                BatchMovement m = new BatchMovement();
                m.setBatchId(b.getId());
                m.setAt(now);
                m.setDocumentNo(wz);
                m.setDocumentType("WZ");
                m.setTarget(released ? "Wydanie po zwolnieniu rezerwacji" : "Wydanie do zamówienia");
                m.setTargetShort(r.getOrderNumber() == null ? "Zamówienie" : r.getOrderNumber());
                m.setOrderId(r.getOrderId());
                m.setOrderNo(r.getOrderNumber());
                m.setBuyerCompanyId(cmd.buyerCompanyId() != null ? cmd.buyerCompanyId() : r.getBuyerCompanyId());
                m.setDelivered(false);
                m.setQuantity(-want);
                m.setBalanceAfter(b.getOnHand());
                m.setUnitCost(b.getUnitCost());
                movements.save(m);
                cogs = cogs.add(b.getUnitCost().multiply(BigDecimal.valueOf(want)));
                // unitCostNet (additive, note 35 §11): batch landed cost, so analytics needs no StockReceived join
                moved.add(mapOf("batchNumber", b.getBatchNo(), "qty", want, "warehouseId", b.getWarehouseId(),
                        "offerId", l.getOfferId(), "unitCostNet", costString(b.getUnitCost())));
            }
            batches.saveAll(locked.values());
            lines.saveAll(scope);
            if (!released && lines.findByReservationId(r.getId()).stream().allMatch(l -> l.open() == 0)) {
                r.setStatus(Reservation.Status.CONSUMED);
            }
            r.setUpdatedAt(now);
            reservations.save(r);
            publish(r.getOrderId(), r.getSellerCompanyId(), "StockConsumed", mapOf("orderId", r.getOrderId(),
                    "shipmentId", cmd.shipmentId(), "reservationId", r.getId(), "wzNumber", wz,
                    "consumedAfterRelease", released, "movements", moved, "cogsNet", Money.pln(cogs.toPlainString())));
            checkLow(r.getSellerCompanyId(), scope.stream().map(l -> Map.entry(l.getOfferId(), l.getWarehouseId()))
                    .collect(Collectors.toSet()));
        }
    }

    // ------------------------------------------------------------------------------------------------ release / expire

    @Transactional
    public void release(ReleaseReservation cmd) {
        for (Reservation r : target(cmd.orderId(), cmd.reservationId())) {
            if (!r.holdsStock()) {
                continue;
            }
            free(r, Reservation.Status.RELEASED, cmd.reason() == null ? "UNSPECIFIED" : cmd.reason());
            publish(r.getOrderId(), r.getSellerCompanyId(), "StockReservationReleased", mapOf(
                    "orderId", r.getOrderId(), "reservationId", r.getId(), "reason", r.getReleaseReason()));
        }
    }

    /** One batch of the expiry job; rows locked with SKIP LOCKED, so instances never collide. */
    @Transactional
    public int expireDue(int limit) {
        List<Reservation> due = reservations.lockExpired(clock.instant(), limit);
        for (Reservation r : due) {
            free(r, Reservation.Status.EXPIRED, "EXPIRED");
            publish(r.getOrderId(), r.getSellerCompanyId(), "StockReservationExpired",
                    mapOf("orderId", r.getOrderId(), "reservationId", r.getId()));
        }
        return due.size();
    }

    private void free(Reservation r, Reservation.Status status, String reason) {
        List<ReservationLine> resLines = lines.findByReservationId(r.getId());
        Map<UUID, Batch> locked = batches.lockByIds(new TreeSet<>(resLines.stream().map(ReservationLine::getBatchId).toList()))
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        for (ReservationLine l : resLines) {
            Batch b = locked.get(l.getBatchId());
            b.setReserved(Math.max(0, b.getReserved() - l.open()));
            if (b.isRecalled()) {
                b.refreshStatus(); // released units of a recalled batch stay blocked (BL-50)
            }
        }
        batches.saveAll(locked.values());
        r.setStatus(status);
        r.setReleaseReason(reason);
        r.setUpdatedAt(clock.instant());
        reservations.save(r);
    }

    /** Reservation(s) addressed by a command: by id when given, else every reservation of the order (all sellers). */
    private List<Reservation> target(UUID orderId, UUID reservationId) {
        if (reservationId != null) {
            return reservations.lockById(reservationId)
                    .filter(r -> orderId == null || r.getOrderId().equals(orderId)).map(List::of).orElse(List.of());
        }
        if (orderId == null) {
            return List.of();
        }
        return reservations.findByOrderId(orderId).stream()
                .map(r -> reservations.lockById(r.getId()).orElse(r)).toList();
    }

    // ------------------------------------------------------------------------------------------------ StockLevelLow

    private void checkLow(UUID seller, Set<Map.Entry<UUID, UUID>> pairs) {
        for (var pair : pairs) {
            StockLevelSetting s = settings.findByOfferIdAndWarehouseId(pair.getKey(), pair.getValue()).orElse(null);
            if (s == null || s.getReorderPoint() <= 0) {
                continue;
            }
            int available = batches.findByOfferIdAndWarehouseId(pair.getKey(), pair.getValue()).stream()
                    .mapToInt(Batch::available).sum();
            if (available < s.getReorderPoint() && !s.isLowNotified()) {
                Product card = products.findById(pair.getKey()).orElse(null);
                // aggregate = the offer (key offerId), not the saga's "Order" aggregate type
                outbox.write(OFFER_AGGREGATE, pair.getKey(), props.topics().events(), "StockLevelLow", 1, seller, mapOf("productId", pair.getKey(),
                        "offerId", pair.getKey(), "sku", card == null ? null : card.getSku(), "warehouseId", pair.getValue(),
                        "available", available, "reorderPoint", s.getReorderPoint(), "sellerCompanyId", seller,
                        "notify", s.notifyRoles()));
                s.setLowNotified(true);
                settings.save(s);
            } else if (available >= s.getReorderPoint() && s.isLowNotified()) {
                s.setLowNotified(false);
                settings.save(s);
            }
        }
    }

    private void publish(UUID aggregateId, UUID tenant, String eventType, Map<String, Object> payload) {
        outbox.write(AGGREGATE, aggregateId, props.topics().events(), eventType, 1, tenant, payload);
    }

    /** Map that tolerates null values (Map.of does not). */
    /** Decimal string with at least 2 dp, trailing zeros beyond them dropped (6.0000 → "6.00", 8.7170 → "8.717"). */
    static String costString(BigDecimal cost) {
        BigDecimal c = (cost == null ? BigDecimal.ZERO : cost).stripTrailingZeros();
        return (c.scale() < 2 ? c.setScale(2) : c).toPlainString();
    }

    static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage;

    @org.springframework.beans.factory.annotation.Autowired
    void setPlanUsage(com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage) {
        this.planUsage = planUsage;
    }
}
