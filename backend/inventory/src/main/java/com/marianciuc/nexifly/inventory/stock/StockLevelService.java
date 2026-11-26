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
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.Offer;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock levels per (offer, warehouse) — SCR-302, reorder points, seller dashboard low-stock list. */
@Service
public class StockLevelService {

    static final Set<String> NOTIFY = Set.of("WSV", "SAL", "OWN");

    private final WarehouseRepository warehouses;
    private final BatchRepository batches;
    private final StockLevelSettingRepository settings;
    private final OfferRepository offers;
    private final MasterProductRepository products;
    private final StockTransferRepository transfers;
    private final RebalanceProposalRepository rebalance;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public StockLevelService(WarehouseRepository warehouses, BatchRepository batches,
                             StockLevelSettingRepository settings, OfferRepository offers,
                             MasterProductRepository products, StockTransferRepository transfers,
                             RebalanceProposalRepository rebalance, JdbcTemplate jdbc, Clock clock) {
        this.warehouses = warehouses;
        this.batches = batches;
        this.settings = settings;
        this.offers = offers;
        this.products = products;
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
        Map<UUID, Offer> offerMap = offers.findAllById(keys.stream().map(Key::offerId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Offer::getId, Function.identity()));
        Map<UUID, MasterProduct> mps = products.findAllById(offerMap.values().stream().map(Offer::getMasterProductId)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(MasterProduct::getId, Function.identity()));

        List<StockLevel> result = new ArrayList<>();
        for (Key k : keys) {
            Offer offer = offerMap.get(k.offerId());
            StockLevelSetting s = cfg.get(k);
            if (offer == null || s == null && grouped.getOrDefault(k, List.of()).isEmpty()) {
                continue;
            }
            if (s == null) {
                s = new StockLevelSetting();
                s.setId(UUID.nameUUIDFromBytes(("sl-" + k.offerId() + k.warehouseId()).getBytes()));
            }
            MasterProduct mp = mps.get(offer.getMasterProductId());
            List<Batch> list = grouped.getOrDefault(k, List.of()).stream()
                    .sorted(Comparator.comparing(Batch::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
                            .thenComparing(Batch::getReceivedAt))
                    .toList();
            BigDecimal value = list.stream().map(b -> b.getUnitCost().multiply(BigDecimal.valueOf(b.getOnHand())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            result.add(new StockLevel(s.getId().toString(), mp == null ? offer.getSku() : mp.getName(),
                    mp == null || mp.getGtin() == null ? "" : mp.getGtin(), whs.get(k.warehouseId()).getCode(),
                    list.stream().mapToInt(Batch::getOnHand).sum(), list.stream().mapToInt(Batch::getReserved).sum(),
                    list.stream().mapToInt(Batch::getBlocked).sum(), inTransit.get(k), s.getReorderPoint(),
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
        s.setReorderPoint(in.reorderPoint());
        s.notifyRoles(notify);
        s.setLowNotified(false);
        settings.save(s);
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
}
