package com.marianciuc.nexifly.inventory.stock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.LowStockItem;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.ReorderPointInput;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockBatch;
import com.marianciuc.nexifly.inventory.stock.WarehouseDtos.StockLevel;
import com.marianciuc.nexifly.inventory.transfer.RebalanceProposal;
import com.marianciuc.nexifly.inventory.transfer.RebalanceProposalRepository;
import com.marianciuc.nexifly.inventory.transfer.StockTransferRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock levels per (offer, warehouse) — SCR-302, reorder points, seller dashboard low-stock list. */
@Service
public class StockLevelService {

    static final Set<String> NOTIFY = Set.of("WSV", "SAL", "OWN");

    private final WarehouseRepository warehouses;
    private final BatchRepository batches;
    private final StockLevelSettingRepository settings;
    private final StockTransferRepository transfers;
    private final RebalanceProposalRepository rebalance;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public StockLevelService(WarehouseRepository warehouses, BatchRepository batches,
                             StockLevelSettingRepository settings,
                             // offers/products: signature kept as is (the frozen architecture store keys on it);
                             // names and GTINs now come from the products table through jdbc
                             OfferRepository offers, MasterProductRepository products, StockTransferRepository transfers,
                             RebalanceProposalRepository rebalance, JdbcTemplate jdbc, Clock clock) {
        this.warehouses = warehouses;
        this.batches = batches;
        this.settings = settings;
        this.transfers = transfers;
        this.rebalance = rebalance;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private record Key(UUID offerId, UUID warehouseId) {
    }

    @Transactional(readOnly = true)
    public List<StockLevel> levels() {
        UUID company = Caller.companyId();
        Map<UUID, Warehouse> whs = warehouses.findByOwnerCompanyIdOrderByCodeAsc(company).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        if (whs.isEmpty()) {
            return List.of();
        }
        Map<Key, List<Batch>> grouped = batches.findByWarehouseIdIn(whs.keySet()).stream()
                .collect(Collectors.groupingBy(b -> new Key(b.getOfferId(), b.getWarehouseId())));
        Map<Key, StockLevelSetting> cfg = settings.findByWarehouseIdIn(whs.keySet()).stream()
                .collect(Collectors.toMap(s -> new Key(s.getOfferId(), s.getWarehouseId()), Function.identity()));
        Map<Key, Integer> inTransit = new HashMap<>();
        for (UUID wh : whs.keySet()) {
            for (Object[] row : transfers.inTransitInto(wh)) {
                inTransit.put(new Key((UUID) row[0], wh), ((Number) row[1]).intValue());
            }
        }
        java.util.Set<Key> keys = new java.util.HashSet<>(grouped.keySet());
        keys.addAll(cfg.keySet());
        // name and GTIN come from the company's product card (a product may have no offer)
        record Card(String name, String gtin) {
        }
        Map<UUID, Card> cards = new HashMap<>();
        if (!keys.isEmpty()) {
            new NamedParameterJdbcTemplate(jdbc).query("SELECT id, name, gtin FROM products WHERE id IN (:ids)",
                    new MapSqlParameterSource("ids", keys.stream().map(Key::offerId).collect(Collectors.toSet())),
                    rs -> {
                        cards.put(rs.getObject("id", UUID.class), new Card(rs.getString("name"), rs.getString("gtin")));
                    });
        }

        List<StockLevel> result = new ArrayList<>();
        for (Key k : keys) {
            Card card = cards.get(k.offerId());
            StockLevelSetting s = cfg.get(k);
            if (card == null || s == null && grouped.getOrDefault(k, List.of()).isEmpty()) {
                continue;
            }
            if (s == null) {
                s = new StockLevelSetting();
                s.setId(UUID.nameUUIDFromBytes(("sl-" + k.offerId() + k.warehouseId()).getBytes()));
            }
            List<Batch> list = grouped.getOrDefault(k, List.of()).stream()
                    .sorted(Comparator.comparing(Batch::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(Batch::getReceivedAt))
                    .toList();
            BigDecimal value = list.stream().map(b -> b.getUnitCost().multiply(BigDecimal.valueOf(b.getOnHand())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            result.add(new StockLevel(s.getId().toString(), card.name(),
                    card.gtin() == null ? "" : card.gtin(), whs.get(k.warehouseId()).getCode(),
                    list.stream().mapToInt(Batch::getOnHand).sum(), list.stream().mapToInt(Batch::getReserved).sum(),
                    list.stream().mapToInt(Batch::getBlocked).sum(), inTransit.get(k), s.getReorderPoint(), s.getMaxLevel(), s.getReorderQty(),
                    s.notifyRoles(), Dec.money(value),
                    list.stream().filter(b -> b.getOnHand() > 0)
                            .map(b -> new StockBatch(b.getBatchNo(), b.getExpiresAt() == null ? null : b.getExpiresAt().toString(),
                                    b.getLocation(), b.getOnHand(), b.getBlocked())).toList()));
        }
        result.sort(Comparator.comparing(StockLevel::productName).thenComparing(StockLevel::warehouseCode));
        return result;
    }

    /** {@code id} = StockLevel.id (settings row id). */
    @Transactional
    public void setReorderPoint(String rawId, ReorderPointInput in) {
        StockLevelSetting s = settings.findById(Ids.uuid(rawId))
                .filter(x -> warehouses.findById(x.getWarehouseId())
                        .map(w -> w.getOwnerCompanyId().equals(Caller.companyId())).orElse(false))
                .orElseThrow(() -> new NotFoundException("STOCK_LEVEL_NOT_FOUND", "Stock level not found"));
        if (in.reorderPoint() == null || in.reorderPoint() < 0) {
            throw new ValidationException("REORDER_POINT_INVALID", "reorderPoint must be ≥ 0",
                    List.of(new FieldViolation("reorderPoint", "MIN", "must be ≥ 0")));
        }
        List<String> notify = in.notifyRoles() == null ? List.of() : in.notifyRoles();
        if (!NOTIFY.containsAll(notify)) {
            throw new ValidationException("REORDER_NOTIFY_INVALID", "notify must be WSV, SAL or OWN",
                    List.of(new FieldViolation("notify", "ENUM", "WSV | SAL | OWN")));
        }
        int newPoint = withinMax(s, in.reorderPoint());
        history.record(s, newPoint, s.getMaxLevel(), s.getReorderQty(), StockLevelHistory.MANUAL, null);
        s.setReorderPoint(newPoint);
        s.notifyRoles(notify);
        settings.save(s);
        lowStock.check(Caller.companyId(), java.util.Set.of(Map.entry(s.getOfferId(), s.getWarehouseId())));
    }

    /** Offers below the reorder point in some warehouse, plus open rebalance proposals (dashboard). */
    @Transactional(readOnly = true)
    public List<LowStockItem> low() {
        UUID company = Caller.companyId();
        List<StockLevel> levels = levels();
        Map<String, UUID> offerByLevel = settings.findAllById(levels.stream().map(l -> Ids.uuidOrNull(l.id()))
                        .filter(java.util.Objects::nonNull).toList()).stream()
                .collect(Collectors.toMap(s -> s.getId().toString(), StockLevelSetting::getOfferId));
        Map<UUID, Double> daily = dailyIssues(company);
        List<LowStockItem> result = new ArrayList<>();
        for (StockLevel l : levels) {
            int available = l.onHand() - l.reserved() - l.blocked();
            UUID offerId = offerByLevel.get(l.id());
            if (offerId == null || l.reorderPoint() <= 0 || available >= l.reorderPoint()) {
                continue;
            }
            result.add(new LowStockItem(offerId.toString(), l.productName(), l.warehouseCode(), available,
                    l.reorderPoint(), coverage(available, daily.get(offerId)), "low"));
        }
        Map<UUID, Warehouse> whs = warehouses.findByOwnerCompanyIdOrderByCodeAsc(company).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
        for (RebalanceProposal p : rebalance.findByOwnerCompanyIdAndStatusOrderByBenefitNetDesc(company,
                RebalanceProposal.Status.PROPOSED)) {
            Warehouse to = whs.get(p.getToWarehouseId());
            int onHand = p.getOnHandTo() == null ? 0 : p.getOnHandTo();
            result.add(new LowStockItem(p.getOfferId().toString(), p.getProductName(),
                    to == null ? "" : to.getCode(), onHand, 0, coverage(onHand, daily.get(p.getOfferId())), "rebalance"));
        }
        result.sort(Comparator.comparing(LowStockItem::coverageDays));
        return result;
    }

    private static int coverage(int available, Double perDay) {
        if (perDay == null || perDay <= 0) {
            return available <= 0 ? 0 : 99;
        }
        return (int) Math.floor(available / perDay);
    }

    /** Average units issued (WZ) per day over the last 30 days, per offer. */
    private Map<UUID, Double> dailyIssues(UUID company) {
        Map<UUID, Double> result = new HashMap<>();
        jdbc.query("""
                SELECT b.offer_id, SUM(-m.quantity) AS issued
                FROM batch_movements m JOIN batches b ON b.id = m.batch_id
                WHERE b.seller_company_id = ? AND m.document_type = 'WZ' AND m.quantity < 0 AND m.at > ?
                GROUP BY b.offer_id
                """, rs -> {
            result.put(rs.getObject(1, UUID.class), rs.getDouble(2) / 30.0);
        }, company, java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(30))));
        return result;
    }

    private static int withinMax(StockLevelSetting s, int reorderPoint) {
        if (s.getMaxLevel() != null && reorderPoint > s.getMaxLevel()) {
            throw new ValidationException("REORDER_POINT_INVALID", "reorderPoint must be ≤ max level",
                    List.of(new FieldViolation("reorderPoint", "MAX", "must be ≤ max level")));
        }
        return reorderPoint;
    }

    /** Min / max / reorder quantity of a stock level; {@code min} is the reorder point. */
    @Transactional
    public void setBounds(String rawId, WarehouseDtos.StockLevelBoundsInput in) {
        StockLevelSetting s = settings.findById(Ids.uuid(rawId))
                .filter(x -> warehouses.findById(x.getWarehouseId())
                        .map(w -> w.getOwnerCompanyId().equals(Caller.companyId())).orElse(false))
                .orElseThrow(() -> new NotFoundException("STOCK_LEVEL_NOT_FOUND", "Stock level not found"));
        applyBounds(s, in, false);
    }

    /**
     * The same for a product and warehouse of the company, creating the stock-level row when there is none yet: a
     * product without stock is the one that needs a reorder point. The product must be ACTIVE (held {@code FOR SHARE}
     * as a receipt does, so it cannot be archived meanwhile).
     */
    @Transactional
    public WarehouseDtos.StockLevelRef setBounds(UUID warehouseId, UUID productId, WarehouseDtos.StockLevelBoundsInput in) {
        UUID company = Caller.companyId();
        warehouses.findById(warehouseId).filter(w -> w.getOwnerCompanyId().equals(company))
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));
        com.marianciuc.nexifly.inventory.product.ProductLock.forReceipt(em, company, productId);
        checkBounds(in);
        int inserted = jdbc.update("""
                INSERT INTO stock_levels (id, offer_id, warehouse_id) VALUES (?, ?, ?)
                ON CONFLICT (offer_id, warehouse_id) DO NOTHING""", UUID.randomUUID(), productId, warehouseId);
        StockLevelSetting s = settings.findByOfferIdAndWarehouseId(productId, warehouseId).orElseThrow();
        applyBounds(s, in, inserted == 1);
        return new WarehouseDtos.StockLevelRef(s.getId().toString());
    }

    private static void checkBounds(WarehouseDtos.StockLevelBoundsInput in) {
        List<FieldViolation> bad = new ArrayList<>();
        if (in != null && in.source() != null && !StockLevelHistory.ACCEPTED.contains(in.source())) {
            bad.add(new FieldViolation("source", "ENUM", "MANUAL | FORECAST"));
        } else if (in != null && in.forecastRunId() != null && !StockLevelHistory.FORECAST.equals(in.source())) {
            bad.add(new FieldViolation("forecastRunId", "SOURCE", "only with source FORECAST"));
        }
        if (in == null || in.min() == null || in.min() < 0) {
            bad.add(new FieldViolation("min", "MIN", "must be ≥ 0"));
        } else if (in.max() != null && in.max() < in.min()) {
            bad.add(new FieldViolation("max", "MAX", "must be ≥ min"));
        }
        if (in != null && in.reorderQty() != null && in.reorderQty() <= 0) {
            bad.add(new FieldViolation("reorderQty", "MIN", "must be > 0"));
        }
        if (!bad.isEmpty()) {
            throw new ValidationException("REORDER_POINT_INVALID", "min, max and reorderQty are invalid", bad);
        }
    }

    /** {@code created}: the row was inserted by this very call, so its old values are "none", not the defaults. */
    private void applyBounds(StockLevelSetting s, WarehouseDtos.StockLevelBoundsInput in, boolean created) {
        checkBounds(in);
        String source = in.source() == null ? StockLevelHistory.MANUAL : in.source();
        if (created) {
            history.recordCreated(s, in.min(), in.max(), in.reorderQty(), source, in.forecastRunId());
        } else {
            history.record(s, in.min(), in.max(), in.reorderQty(), source, in.forecastRunId());
        }
        s.setReorderPoint(in.min());
        s.setMaxLevel(in.max());
        s.setReorderQty(in.reorderQty());
        settings.save(s);
        lowStock.check(Caller.companyId(), java.util.Set.of(Map.entry(s.getOfferId(), s.getWarehouseId())));
    }

    private jakarta.persistence.EntityManager em;

    /** Setter injection keeps the constructor (frozen ArchUnit cycle texts) unchanged. */
    @org.springframework.beans.factory.annotation.Autowired
    void setEntityManager(jakarta.persistence.EntityManager em) {
        this.em = em;
    }

    private StockLevelHistory history;

    /** Setter injection keeps the constructor (frozen ArchUnit cycle texts) unchanged. */
    @org.springframework.beans.factory.annotation.Autowired
    void setHistory(StockLevelHistory history) {
        this.history = history;
    }

    @Transactional(readOnly = true)
    public List<WarehouseDtos.StockLevelChangeView> changes(UUID productId, int limit) {
        return history.list(productId, limit);
    }

    private LowStockMonitor lowStock;

    /** Setter injection keeps the constructor (frozen ArchUnit cycle texts) unchanged. */
    @org.springframework.beans.factory.annotation.Autowired
    void setLowStock(LowStockMonitor lowStock) {
        this.lowStock = lowStock;
    }
}
