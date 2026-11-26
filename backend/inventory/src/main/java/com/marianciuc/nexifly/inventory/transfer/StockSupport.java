package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.catalog.MasterProduct;
import com.marianciuc.nexifly.inventory.catalog.MasterProductRepository;
import com.marianciuc.nexifly.inventory.catalog.Offer;
import com.marianciuc.nexifly.inventory.catalog.OfferRepository;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import org.springframework.stereotype.Component;

/** Shared lookups and batch-card helpers for transfers and fulfilment. */
@Component
public class StockSupport {

    /** FEFO: earliest expiry first (no expiry last), then oldest receipt, then id (stable). */
    public static final Comparator<Batch> FEFO = Comparator
            .comparing(Batch::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Batch::getReceivedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Batch::getId);

    private final WarehouseRepository warehouses;
    private final OfferRepository offers;
    private final MasterProductRepository products;
    private final BatchMovementRepository movements;

    public StockSupport(WarehouseRepository warehouses, OfferRepository offers, MasterProductRepository products,
                        BatchMovementRepository movements) {
        this.warehouses = warehouses;
        this.offers = offers;
        this.products = products;
        this.movements = movements;
    }

    public Map<UUID, Warehouse> warehousesOf(UUID companyId) {
        return warehouses.findByOwnerCompanyIdOrderByCodeAsc(companyId).stream()
                .collect(Collectors.toMap(Warehouse::getId, Function.identity()));
    }

    public Map<UUID, Warehouse> warehousesById(Collection<UUID> ids) {
        return warehouses.findByIdIn(ids).stream().collect(Collectors.toMap(Warehouse::getId, Function.identity()));
    }

    public Optional<Warehouse> warehouseByCode(UUID companyId, String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return warehouses.findByOwnerCompanyIdAndCode(companyId, code.trim());
    }

    public Warehouse ownWarehouse(UUID companyId, UUID warehouseId) {
        return warehouses.findById(warehouseId).filter(w -> w.getOwnerCompanyId().equals(companyId))
                .orElseThrow(() -> new NotFoundException("Warehouse not found"));
    }

    public Map<UUID, Offer> offers(Collection<UUID> ids) {
        return offers.findAllById(ids).stream().collect(Collectors.toMap(Offer::getId, Function.identity()));
    }

    /** Master-product name per offer id. */
    public Map<UUID, String> productNames(Collection<UUID> offerIds) {
        Map<UUID, Offer> byId = offers(offerIds);
        Map<UUID, MasterProduct> mp = products.findAllById(byId.values().stream().map(Offer::getMasterProductId)
                .distinct().toList()).stream().collect(Collectors.toMap(MasterProduct::getId, Function.identity()));
        Map<UUID, String> names = new HashMap<>();
        byId.forEach((id, o) -> {
            MasterProduct p = mp.get(o.getMasterProductId());
            names.put(id, p != null ? p.getName() : o.getSku());
        });
        return names;
    }

    public boolean usable(Batch b, LocalDate today) {
        return !"BLOCKED".equals(b.getStatus()) && !"CONSUMED".equals(b.getStatus())
                && (b.getExpiresAt() == null || !b.getExpiresAt().isBefore(today));
    }

    /** Weighted average unit cost of allocations (batch, qty). */
    public static BigDecimal weightedCost(List<Map.Entry<Batch, Integer>> allocations) {
        BigDecimal value = BigDecimal.ZERO;
        int qty = 0;
        for (Map.Entry<Batch, Integer> a : allocations) {
            value = value.add(a.getKey().getUnitCost().multiply(BigDecimal.valueOf(a.getValue())));
            qty += a.getValue();
        }
        return qty == 0 ? BigDecimal.ZERO : value.divide(BigDecimal.valueOf(qty), 4, RoundingMode.HALF_UP);
    }

    /** Appends a batch-card line (signed quantity, balance after the change). */
    public void movement(Batch batch, Instant at, String documentNo, String type, String target, String targetShort,
                         int signedQty) {
        BatchMovement m = new BatchMovement();
        m.setBatchId(batch.getId());
        m.setAt(at);
        m.setDocumentNo(documentNo);
        m.setDocumentType(type);
        m.setTarget(target == null ? "" : target);
        m.setTargetShort(targetShort == null ? "" : targetShort);
        m.setQuantity(signedQty);
        m.setBalanceAfter(batch.getOnHand());
        m.setUnitCost(batch.getUnitCost());
        movements.save(m);
    }
}
