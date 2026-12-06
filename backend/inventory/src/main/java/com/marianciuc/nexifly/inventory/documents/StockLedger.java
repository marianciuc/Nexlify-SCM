package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.inventory.product.ProductLock;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.location.LocationService;
import com.marianciuc.nexifly.inventory.location.WarehouseLocation;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.StockLevelSetting;
import com.marianciuc.nexifly.inventory.stock.StockLevelSettingRepository;

/**
 * Every quantity/cost change of a batch goes through here: rows are locked first with
 * {@link BatchRepository#lockByOfferIds} (same statement and id order as the saga reservation code → no deadlocks),
 * and each change appends a batch-card line ({@link BatchMovement}) with the balance after it.
 */
@Component
public class StockLedger {

    private final BatchRepository batches;
    private final StockLevelSettingRepository levels;
    private final EntityManager em;
    private final NamedParameterJdbcTemplate jdbc;
    private LowStockMonitor lowStock;

    public StockLedger(BatchRepository batches, StockLevelSettingRepository levels, EntityManager em,
                       NamedParameterJdbcTemplate jdbc) {
        this.batches = batches;
        this.levels = levels;
        this.em = em;
        this.jdbc = jdbc;
    }

    /** Locked batches of the offers (all warehouses), ordered by id. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Locked lockOffers(Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return new Locked(new ArrayList<>());
        }
        return new Locked(new ArrayList<>(batches.lockByOfferIds(new LinkedHashSet<>(offerIds))));
    }

    /**
     * Set of locked batches; batches created during the operation are added so later lines can merge into them.
     * Lookups by key and id are hash-indexed. It also carries the per-document state of a bulk receipt
     * ({@link #prepareReceipts}): products already locked, level rows known to exist, resolved locations and the
     * (product, warehouse) pairs whose low-stock check is deferred to {@link #finishReceipts}.
     */
    public static final class Locked {
        private record Key(UUID warehouseId, UUID offerId, String batchNo) {
        }

        private final List<Batch> rows;
        private final Map<Key, Batch> byKey = new HashMap<>();
        private final Map<UUID, Batch> byId = new HashMap<>();
        private final Map<String, WarehouseLocation> places = new HashMap<>();
        private final Set<UUID> productsLocked = new HashSet<>();
        private UUID preparedWarehouse;
        private Set<Map.Entry<UUID, UUID>> levelRows; // null = not preloaded: ask the repository per line
        private Set<Map.Entry<UUID, UUID>> deferredLowStock; // null = check per line

        Locked(List<Batch> rows) {
            this.rows = rows;
            rows.forEach(this::index);
        }

        private void index(Batch b) {
            byKey.put(new Key(b.getWarehouseId(), b.getOfferId(), b.getBatchNo()), b);
            byId.put(b.getId(), b);
        }

        public Optional<Batch> byId(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        public Optional<Batch> byKey(UUID warehouseId, UUID offerId, String batchNo) {
            return Optional.ofNullable(byKey.get(new Key(warehouseId, offerId, batchNo)));
        }

        public List<Batch> inWarehouse(UUID warehouseId, UUID offerId) {
            return rows.stream().filter(b -> b.getWarehouseId().equals(warehouseId) && b.getOfferId().equals(offerId))
                    .toList();
        }

        void add(Batch batch) {
            rows.add(batch);
            index(batch);
        }
    }

    /**
     * Prepares a document that receives many lines into one warehouse: locks the products once (id order, as
     * {@link ProductLock#forReceipt}), loads the existing level rows in one query, and defers the low-stock check to
     * {@link #finishReceipts}. Without it {@link #receive} does each of these per line, and each query would flush the
     * ever-growing persistence context.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void prepareReceipts(Locked locked, UUID companyId, UUID warehouseId, Collection<UUID> offerIds) {
        Set<UUID> ids = new LinkedHashSet<>(offerIds);
        ProductLock.forReceipt(em, companyId, ids);
        locked.productsLocked.addAll(ids);
        Set<Map.Entry<UUID, UUID>> known = new HashSet<>();
        if (!ids.isEmpty()) {
            jdbc.query("SELECT offer_id FROM stock_levels WHERE warehouse_id = :wh AND offer_id IN (:ids)",
                    new MapSqlParameterSource("wh", warehouseId).addValue("ids", ids),
                    rs -> {
                        known.add(Map.entry(rs.getObject("offer_id", UUID.class), warehouseId));
                    });
        }
        locked.preparedWarehouse = warehouseId;
        locked.levelRows = known;
        locked.deferredLowStock = new LinkedHashSet<>();
    }

    /** The low-stock check of a prepared document: once per (product, warehouse) after every line. */
    public void finishReceipts(UUID companyId, Locked locked) {
        if (locked.deferredLowStock != null && !locked.deferredLowStock.isEmpty()) {
            lowStock.check(companyId, locked.deferredLowStock);
            locked.deferredLowStock.clear();
        }
    }

    /** Booking context shared by the movements of one document. */
    public record Booking(String documentNo, String documentType, Instant at, String target, String targetShort,
                          UUID counterpartyId, String buyerName) {

        public Booking(String documentNo, String documentType, Instant at, String target, String targetShort) {
            this(documentNo, documentType, at, target, targetShort, null, null);
        }

        public Booking(String documentNo, String documentType, Instant at, String target, String targetShort,
                       UUID counterpartyId) {
            this(documentNo, documentType, at, target, targetShort, counterpartyId, null);
        }
    }

    /** Receipt into a batch (PZ, PW, MM+): merges into the existing (warehouse, offer, batchNo) row or creates it. */
    public record Receipt(UUID sellerCompanyId, UUID offerId, UUID warehouseId, String batchNo, LocalDate expiresAt,
                          String location, int quantity, BigDecimal unitCost, String receiptNo, String supplierName) {
    }

    // Setter injection keeps the constructor above unchanged (the ArchUnit freeze store records it).
    private LocationService locations;

    @org.springframework.beans.factory.annotation.Autowired
    void setLowStock(LowStockMonitor lowStock) {
        this.lowStock = lowStock;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setLocations(LocationService locations) {
        this.locations = locations;
    }

    public Batch receive(Locked locked, Receipt r, Booking booking) {
        if (!locked.productsLocked.contains(r.offerId())) {
            ProductLock.forReceipt(em, r.sellerCompanyId(), r.offerId());
            locked.productsLocked.add(r.offerId());
        }
        Optional<Batch> existing = locked.byKey(r.warehouseId(), r.offerId(), r.batchNo());
        Batch batch;
        if (existing.isPresent()) {
            batch = existing.get();
            int newOnHand = batch.getOnHand() + r.quantity();
            if (newOnHand > 0) {
                BigDecimal value = batch.getUnitCost().multiply(BigDecimal.valueOf(batch.getOnHand()))
                        .add(r.unitCost().multiply(BigDecimal.valueOf(r.quantity())));
                batch.setUnitCost(batch.getOnHand() <= 0 ? r.unitCost()
                        : value.divide(BigDecimal.valueOf(newOnHand), 4, RoundingMode.HALF_UP));
            }
            batch.setReceived(batch.getReceived() + r.quantity());
            batch.setOnHand(newOnHand);
            if (batch.getExpiresAt() == null) {
                batch.setExpiresAt(r.expiresAt());
            }
            batch.refreshStatus();
        } else {
            batch = new Batch();
            batch.setId(UUID.randomUUID());
            batch.setSellerCompanyId(r.sellerCompanyId());
            batch.setOfferId(r.offerId());
            batch.setWarehouseId(r.warehouseId());
            batch.setBatchNo(r.batchNo());
            batch.setReceiptNo(r.receiptNo());
            batch.setReceivedAt(booking.at());
            batch.setSupplierName(r.supplierName() == null ? "" : r.supplierName());
            batch.setExpiresAt(r.expiresAt());
            String placeKey = r.warehouseId() + "|" + (r.location() == null ? "" : r.location().trim());
            WarehouseLocation place = locked.places.get(placeKey);
            if (place == null) {
                place = locations.resolveForReceipt(r.sellerCompanyId(), r.warehouseId(), r.location());
                locked.places.put(placeKey, place);
            }
            batch.placeAt(place.getId(), place.getCode());
            batch.setReceived(r.quantity());
            batch.setOnHand(r.quantity());
            batch.setUnitCost(r.unitCost().setScale(4, RoundingMode.HALF_UP));
            batch.refreshStatus();
            em.persist(batch);
            locked.add(batch);
        }
        ensureLevelRow(locked, r.offerId(), r.warehouseId());
        movement(batch, booking, r.quantity(), r.unitCost());
        if (locked.deferredLowStock != null && r.warehouseId().equals(locked.preparedWarehouse)) {
            locked.deferredLowStock.add(Map.entry(r.offerId(), r.warehouseId()));
        } else {
            lowStock.check(r.sellerCompanyId(), Set.of(Map.entry(r.offerId(), r.warehouseId())));
        }
        return batch;
    }

    /** Issue from a locked batch (WZ, RW, MM−); the caller checked {@code quantity ≤ available}. */
    public BatchMovement issue(Batch batch, int quantity, Booking booking) {
        batch.setOnHand(batch.getOnHand() - quantity);
        batch.refreshStatus();
        return movement(batch, booking, -quantity, batch.getUnitCost());
    }

    /**
     * Signed stocktake/storno adjustment of on-hand. A shortage first consumes the blocked quantity, never the reserved
     * one (the caller rejects shortages that would cut into reservations).
     */
    public BatchMovement adjust(Batch batch, int delta, Booking booking, boolean alsoReceived) {
        if (delta > 0) {
            ProductLock.forReceipt(em, batch.getSellerCompanyId(), batch.getOfferId());
        }
        int onHand = batch.getOnHand() + delta;
        batch.setOnHand(onHand);
        if (alsoReceived) {
            batch.setReceived(Math.max(0, batch.getReceived() + delta));
        }
        if (batch.getReserved() + batch.getBlocked() > onHand) {
            batch.setBlocked(Math.max(0, onHand - batch.getReserved()));
        }
        if (batch.getBlocked() == 0) {
            batch.setBlockReason(null);
        }
        batch.refreshStatus();
        return movement(batch, booking, delta, batch.getUnitCost());
    }

    /** Cost-only change (PZK): quantity 0 on the batch card. */
    public BatchMovement revalue(Batch batch, BigDecimal newUnitCost, Booking booking) {
        batch.setUnitCost(newUnitCost.setScale(4, RoundingMode.HALF_UP));
        return movement(batch, booking, 0, batch.getUnitCost());
    }

    public BatchMovement movement(Batch batch, Booking booking, int quantity, BigDecimal unitCost) {
        BatchMovement m = new BatchMovement();
        m.setId(UUID.randomUUID());
        m.setBatchId(batch.getId());
        m.setAt(booking.at());
        m.setDocumentNo(booking.documentNo());
        m.setDocumentType(booking.documentType());
        m.setTarget(trim(booking.target(), 255));
        m.setTargetShort(trim(booking.targetShort(), 128));
        m.setQuantity(quantity);
        m.setBalanceAfter(batch.getOnHand());
        m.setUnitCost(unitCost == null ? BigDecimal.ZERO : unitCost.setScale(4, RoundingMode.HALF_UP));
        m.setCounterpartyId(booking.counterpartyId());
        m.setBuyerName(booking.buyerName() == null ? null : trim(booking.buyerName(), 255));
        m.setActor(documentActor());
        em.persist(m);
        return m;
    }

    /** The booking user, null outside a user request (no system actor on the card). */
    private static String documentActor() {
        String actor = com.marianciuc.nexifly.inventory.common.Caller.actor();
        return "SYSTEM".equals(actor) ? null : actor;
    }

    /**
     * Keeps {@code products.unit_cost} = weighted average cost of the on-hand batches (all warehouses), and mirrors the
     * same value to {@code offers.unit_cost} when the offer row exists; products without stock keep their last cost.
     * Plain SQL so the catalog entity's optimistic version is not bumped.
     */
    public void refreshOfferCosts(Collection<UUID> offerIds) {
        if (offerIds.isEmpty()) {
            return;
        }
        em.flush();
        MapSqlParameterSource ids = new MapSqlParameterSource("ids", new LinkedHashSet<>(offerIds));
        jdbc.update("""
                UPDATE products p SET unit_cost = s.avg_cost
                FROM (SELECT offer_id, ROUND(SUM(on_hand * unit_cost) / SUM(on_hand), 4) AS avg_cost
                      FROM batches WHERE offer_id IN (:ids) GROUP BY offer_id HAVING SUM(on_hand) > 0) s
                WHERE p.id = s.offer_id
                """, ids);
        jdbc.update("""
                UPDATE offers o SET unit_cost = p.unit_cost
                FROM products p
                WHERE o.id = p.id AND o.id IN (:ids)
                  AND p.id IN (SELECT offer_id FROM batches WHERE offer_id IN (:ids) GROUP BY offer_id
                               HAVING SUM(on_hand) > 0)
                """, ids);
    }

    private void ensureLevelRow(Locked locked, UUID offerId, UUID warehouseId) {
        if (locked.levelRows != null && warehouseId.equals(locked.preparedWarehouse)) { // prepared document: the rows were loaded once, new ones are tracked here
            if (locked.levelRows.add(Map.entry(offerId, warehouseId))) {
                newLevelRow(offerId, warehouseId);
            }
        } else if (levels.findByOfferIdAndWarehouseId(offerId, warehouseId).isEmpty()) {
            newLevelRow(offerId, warehouseId);
        }
    }

    /**
     * Conflict-safe: the stock-level bounds endpoint may create the same (product, warehouse) row meanwhile, so the row
     * is inserted with {@code ON CONFLICT DO NOTHING} (column defaults are those of a new entity).
     */
    private void newLevelRow(UUID offerId, UUID warehouseId) {
        jdbc.update("""
                INSERT INTO stock_levels (id, offer_id, warehouse_id) VALUES (:id, :offer, :wh)
                ON CONFLICT (offer_id, warehouse_id) DO NOTHING""",
                new MapSqlParameterSource("id", UUID.randomUUID()).addValue("offer", offerId).addValue("wh", warehouseId));
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
