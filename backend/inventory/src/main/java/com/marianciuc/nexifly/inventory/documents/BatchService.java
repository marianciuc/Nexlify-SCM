package com.marianciuc.nexifly.inventory.documents;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BatchMovementView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BatchView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BlockBatchInput;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

/** SCR-303 / SCR-304 batches with their batch card, DLG-303 blocking (frontend {@code warehouse/batches.ts}). */
@Service
public class BatchService {

    private final BatchRepository batches;
    private final BatchMovementRepository movements;
    private final StockRefs refs;
    private final LowStockMonitor lowStock;

    public BatchService(BatchRepository batches, BatchMovementRepository movements, StockRefs refs,
                        LowStockMonitor lowStock) {
        this.batches = batches;
        this.movements = movements;
        this.refs = refs;
        this.lowStock = lowStock;
    }

    @Transactional(readOnly = true)
    public List<BatchView> list(String warehouseCode) {
        UUID company = Caller.companyId();
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        List<Batch> rows = batches.findBySellerCompanyId(company).stream()
                .filter(b -> warehouseCode == null || warehouseCode.isBlank()
                        || (wh.containsKey(b.getWarehouseId()) && wh.get(b.getWarehouseId()).getCode().equals(warehouseCode.trim())))
                .sorted(Comparator.comparing(Batch::getReceivedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Batch::getBatchNo))
                .toList();
        return views(rows, wh);
    }

    /** By id, or by batch number (the SCR-304 route param of the fixtures); unknown/foreign → 404. */
    @Transactional(readOnly = true)
    public BatchView get(String idOrNumber) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuidOrNull(idOrNumber);
        Batch batch = (id != null ? batches.findById(id).stream()
                : batches.findBySellerCompanyId(company).stream()
                .filter(b -> b.getBatchNo().equals(idOrNumber))
                .sorted(Comparator.comparing(Batch::getReceivedAt, Comparator.nullsLast(Comparator.reverseOrder()))))
                .filter(b -> company.equals(b.getSellerCompanyId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Batch not found"));
        return views(List.of(batch), refs.warehouses(company)).getFirst();
    }

    /**
     * DLG-303: sets the blocked quantity of the batch (absolute, 0 = unblock). Blocked stock is excluded from
     * reservations, so it may not cut into the already reserved quantity ({@code reserved + blocked ≤ onHand}).
     */
    @Transactional
    public void block(String idOrNumber, BlockBatchInput in) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuid(idOrNumber);
        if (in == null || in.quantity() == null || in.quantity() < 0) {
            throw new ValidationException("BATCH_BLOCK_INVALID", "Quantity must be zero or positive",
                    List.of(new FieldViolation("quantity", "BATCH_BLOCK_INVALID", "must be >= 0")));
        }
        if (in.quantity() > 0 && (in.reason() == null || in.reason().isBlank())) {
            throw new ValidationException("BATCH_BLOCK_INVALID", "Reason is required",
                    List.of(new FieldViolation("reason", "BATCH_BLOCK_INVALID", "required")));
        }
        Batch batch = batches.lockByIds(List.of(id)).stream()
                .filter(b -> company.equals(b.getSellerCompanyId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Batch not found"));
        if (batch.isRecalled()) {
            throw new ConflictException("BATCH_ALREADY_RECALLED", "Batch " + batch.getBatchNo() + " is recalled");
        }
        if (batch.getOnHand() == 0 || "CONSUMED".equals(batch.getStatus())) {
            throw new ConflictException("BATCH_ALREADY_CONSUMED", "Batch already consumed");
        }
        int blocked = Math.min(batch.getOnHand(), in.quantity());
        if (blocked + batch.getReserved() > batch.getOnHand()) {
            int max = batch.getOnHand() - batch.getReserved();
            throw new ValidationException("BATCH_INSUFFICIENT_QTY",
                    "Only " + max + " units can be blocked; the rest is reserved for orders",
                    List.of(new FieldViolation("quantity", "BATCH_INSUFFICIENT_QTY", String.valueOf(max))));
        }
        batch.setBlocked(blocked);
        String reason = in.reason() == null ? null : in.reason().trim();
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        String text = blocked == 0 ? null : note == null ? reason : reason + " — " + note;
        batch.setBlockReason(text == null || text.length() <= 255 ? text : text.substring(0, 255));
        batch.refreshStatus();
        lowStock.check(company, java.util.Set.of(Map.entry(batch.getOfferId(), batch.getWarehouseId())));
    }

    List<BatchView> views(List<Batch> rows, Map<UUID, Warehouse> wh) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<BatchMovement>> cards = movements.findByBatchIdInOrderByAtAsc(rows.stream().map(Batch::getId).toList())
                .stream().collect(Collectors.groupingBy(BatchMovement::getBatchId));
        Map<UUID, ProductInfo> products = refs.products(rows.stream().map(Batch::getOfferId).collect(Collectors.toSet()));
        return rows.stream().map(b -> view(b, wh.get(b.getWarehouseId()), products.get(b.getOfferId()),
                cards.getOrDefault(b.getId(), List.of()))).toList();
    }

    static BatchView view(Batch b, Warehouse w, ProductInfo p, List<BatchMovement> card) {
        return new BatchView(
                b.getId().toString(),
                b.getBatchNo(),
                p == null ? "" : p.name(),
                p == null ? null : p.gtin(),
                w == null ? "" : w.getCode(),
                w == null ? "" : w.getName(),
                b.getReceiptNo(),
                b.getReceivedAt() == null ? null : b.getReceivedAt().toString(),
                b.getSupplierName(),
                b.getExpiresAt() == null ? null : b.getExpiresAt().toString(),
                b.getLocation(),
                b.getReceived(),
                b.getOnHand(),
                b.getBlocked(),
                b.getBlockReason(),
                Dec.money(b.getUnitCost()),
                b.getPendingCostDelta() == null ? null : Dec.money(b.getPendingCostDelta()),
                b.getCostCorrections() == 0 ? null : b.getCostCorrections(),
                b.getStatus(),
                card.stream().map(BatchService::movement).toList(),
                b.getRecalledAt() == null ? null : b.getRecalledAt().toString(),
                b.getRecallReason());
    }

    static BatchMovementView movement(BatchMovement m) {
        return new BatchMovementView(m.getId().toString(), m.getAt().toString(), m.getDocumentNo(),
                m.getDocumentType(), m.getTarget(), m.getTargetShort(), m.getOrderNo(), m.getBuyerName(),
                m.getDelivered(), m.getQuantity(), m.getBalanceAfter(), Dec.money(m.getUnitCost()));
    }
}
