package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.LayerValuation.Layer;
import com.marianciuc.nexifly.inventory.documents.LayerValuation.Move;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.StockValuation;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.ValuationLayer;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.ValuationLine;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.ValuationWarehouse;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

/**
 * {@code GET /api/v1/inventory/valuation?warehouseId=&at=&offerId=} — stock value on a date (vault note 34 §2
 * {@code inventory_value = Σ on_hand × unit_cost} per batch, §6 batch-layer method, §9). For "now" the current
 * batch rows are used; for a past date every batch is replayed from its card ({@link LayerValuation}).
 */
@Service
public class ValuationService {

    static final String METHOD = "BATCH_LAYER";

    private final BatchRepository batches;
    private final BatchMovementRepository movements;
    private final StockRefs refs;
    private final Clock clock;

    public ValuationService(BatchRepository batches, BatchMovementRepository movements, StockRefs refs, Clock clock) {
        this.batches = batches;
        this.movements = movements;
        this.refs = refs;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public StockValuation valuation(String warehouse, String at, String offerId) {
        UUID company = Caller.companyId();
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        Warehouse only = null;
        if (warehouse != null && !warehouse.isBlank()) {
            UUID id = Ids.uuidOrNull(warehouse.trim());
            only = (id != null ? java.util.Optional.ofNullable(wh.get(id)) : refs.ownWarehouse(company, warehouse))
                    .orElseThrow(() -> new NotFoundException("Warehouse not found"));
        }
        UUID offer = offerId == null || offerId.isBlank() ? null : Ids.uuid(offerId.trim());
        Instant now = clock.instant();
        Instant when = instant(at, now);
        boolean current = !when.isBefore(now);

        UUID onlyId = only == null ? null : only.getId();
        List<Batch> rows = batches.findBySellerCompanyId(company).stream()
                .filter(b -> onlyId == null || onlyId.equals(b.getWarehouseId()))
                .filter(b -> offer == null || offer.equals(b.getOfferId()))
                .toList();
        Map<UUID, List<BatchMovement>> cards = current || rows.isEmpty() ? Map.of()
                : movements.findByBatchIdInOrderByAtAsc(rows.stream().map(Batch::getId).toList()).stream()
                .collect(Collectors.groupingBy(BatchMovement::getBatchId));

        record Valued(Batch batch, Layer layer) {
        }
        List<Valued> valued = new ArrayList<>();
        for (Batch b : rows) {
            Layer layer = current ? new Layer(b.getOnHand(), scale4(b.getUnitCost()))
                    : LayerValuation.at(cards.getOrDefault(b.getId(), List.of()).stream()
                    .map(m -> new Move(m.getAt(), m.getQuantity(), m.getBalanceAfter(), m.getUnitCost())).toList(),
                    when, b.getReceivedAt(), b.getOnHand(), b.getUnitCost());
            if (layer.quantity() > 0) {
                valued.add(new Valued(b, layer));
            }
        }

        Map<UUID, ProductInfo> products = refs.products(valued.stream().map(v -> v.batch().getOfferId())
                .collect(Collectors.toSet()));
        Map<String, List<Valued>> byLine = valued.stream()
                .sorted(Comparator.comparing((Valued v) -> code(wh.get(v.batch().getWarehouseId())))
                        .thenComparing(v -> name(products.get(v.batch().getOfferId())))
                        .thenComparing(v -> v.batch().getReceivedAt(), Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.groupingBy(v -> v.batch().getWarehouseId() + "|" + v.batch().getOfferId(),
                        LinkedHashMap::new, Collectors.toList()));
        List<ValuationLine> lines = new ArrayList<>();
        Map<UUID, int[]> qtyByWh = new LinkedHashMap<>();
        Map<UUID, BigDecimal> valueByWh = new LinkedHashMap<>();
        int totalQty = 0;
        BigDecimal total = BigDecimal.ZERO;
        for (List<Valued> group : byLine.values()) {
            Batch first = group.getFirst().batch();
            ProductInfo p = products.get(first.getOfferId());
            int qty = 0;
            BigDecimal value = BigDecimal.ZERO;
            List<ValuationLayer> layers = new ArrayList<>();
            for (Valued v : group) {
                Batch b = v.batch();
                qty += v.layer().quantity();
                value = value.add(v.layer().value());
                layers.add(new ValuationLayer(b.getId().toString(), b.getBatchNo(), b.getReceiptNo(),
                        b.getReceivedAt() == null ? null : b.getReceivedAt().toString(),
                        b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), v.layer().quantity(),
                        v.layer().unitCost().toPlainString(), Dec.money(v.layer().value())));
            }
            BigDecimal avg = value.divide(BigDecimal.valueOf(qty), 4, RoundingMode.HALF_UP);
            lines.add(new ValuationLine(first.getOfferId().toString(), name(p), p == null ? null : p.gtin(),
                    code(wh.get(first.getWarehouseId())), qty, avg.toPlainString(), Dec.money(value), layers));
            qtyByWh.computeIfAbsent(first.getWarehouseId(), k -> new int[1])[0] += qty;
            valueByWh.merge(first.getWarehouseId(), value, BigDecimal::add);
            totalQty += qty;
            total = total.add(value);
        }
        List<ValuationWarehouse> warehouses = qtyByWh.keySet().stream()
                .sorted(Comparator.comparing(id -> code(wh.get(id))))
                .map(id -> new ValuationWarehouse(code(wh.get(id)), wh.get(id) == null ? "" : wh.get(id).getName(),
                        qtyByWh.get(id)[0], Dec.money(valueByWh.get(id))))
                .toList();
        return new StockValuation(when.toString(), METHOD, current ? "CURRENT" : "LEDGER", "PLN",
                only == null ? null : only.getCode(), totalQty, Dec.money(total), warehouses, lines);
    }

    /** {@code at}: ISO date (end of that day, Europe/Warsaw) or ISO instant; absent → now. */
    static Instant instant(String at, Instant now) {
        if (at == null || at.isBlank()) {
            return now;
        }
        String raw = at.trim();
        try {
            if (raw.length() == 10) {
                return LocalDate.parse(raw).plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant().minusNanos(1);
            }
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Invalid 'at': expected YYYY-MM-DD or an ISO instant");
        }
    }

    private static BigDecimal scale4(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(4, RoundingMode.HALF_UP);
    }

    private static String code(Warehouse w) {
        return w == null ? "" : w.getCode();
    }

    private static String name(ProductInfo p) {
        return p == null ? "" : p.name();
    }
}
