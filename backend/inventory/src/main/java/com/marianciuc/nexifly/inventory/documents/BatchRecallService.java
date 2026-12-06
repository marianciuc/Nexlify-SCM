package com.marianciuc.nexifly.inventory.documents;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.BatchRecallView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RecallAffectedOrder;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RecallBatchInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RecalledBatch;
import com.marianciuc.nexifly.inventory.documents.TraceQueries.AffectedOrder;
import com.marianciuc.nexifly.inventory.documents.TraceQueries.Link;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

/**
 * BL-50 batch recall (vault note 34 §8 «Отзыв партии», DLG-304): {@code POST /inventory/batches/{id}/recall {reason}}.
 *
 * <p>The batch and every batch its stock moved into by MM (forward trace, depth ≤ {@link TraceService#MAX_DEPTH}) become
 * RECALLED: terminal, never reservable again ({@link Batch#available()} = 0), every unit that is not reserved is
 * blocked. Open reservations are left to the orders (the buyers are told; cancelling is their decision). One
 * {@code BatchRecalled} event (key offerId) names the affected orders and buyer companies of the forward trace — issued
 * by WZ or still reserved — for the notifications of the buyers and the seller. Costs never enter the event.
 */
@Service
public class BatchRecallService {

    public static final String BATCH_RECALLED = "BatchRecalled";

    private final BatchRepository batches;
    private final TraceQueries queries;
    private final StockRefs refs;
    private final StockEvents events;
    private final Clock clock;
    private final LowStockMonitor lowStock;

    public BatchRecallService(BatchRepository batches, TraceQueries queries, StockRefs refs, StockEvents events,
                              LowStockMonitor lowStock, Clock clock) {
        this.batches = batches;
        this.queries = queries;
        this.refs = refs;
        this.events = events;
        this.clock = clock;
        this.lowStock = lowStock;
    }

    @Transactional
    public BatchRecallView recall(String batchId, RecallBatchInput in) {
        UUID company = Caller.companyId();
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty()) {
            throw new ValidationException("BATCH_RECALL_INVALID", "Reason is required",
                    List.of(new FieldViolation("reason", "BATCH_RECALL_INVALID", "required")));
        }
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        String text = note == null ? reason : reason + " — " + note;
        text = text.length() <= 255 ? text : text.substring(0, 255);

        UUID id = Ids.uuid(batchId);
        Batch root = batches.lockByIds(List.of(id)).stream().filter(b -> company.equals(b.getSellerCompanyId()))
                .findFirst().orElseThrow(() -> new NotFoundException("Batch not found"));
        if (root.isRecalled()) {
            throw new ConflictException("BATCH_ALREADY_RECALLED", "Batch " + root.getBatchNo() + " is already recalled");
        }
        // Forward closure over MM moves (same seller, batch number and offer by construction of the links).
        Set<UUID> ids = new LinkedHashSet<>(List.of(root.getId()));
        List<UUID> frontier = List.of(root.getId());
        for (int depth = 1; depth < TraceService.MAX_DEPTH && !frontier.isEmpty(); depth++) {
            List<UUID> next = new ArrayList<>();
            for (UUID b : frontier) {
                for (Link link : queries.movedInto(b)) {
                    if (ids.add(link.batchId())) {
                        next.add(link.batchId());
                    }
                }
            }
            frontier = next;
        }
        Map<UUID, Batch> locked = new LinkedHashMap<>();
        batches.lockByIds(ids).stream().filter(b -> company.equals(b.getSellerCompanyId()))
                .forEach(b -> locked.put(b.getId(), b));
        Instant now = clock.instant();
        String actor = Caller.actor();
        for (Batch b : locked.values()) {
            if (b.isRecalled()) {
                continue; // a moved part recalled earlier keeps its own reason
            }
            b.setRecalledAt(now);
            b.setRecallReason(text);
            b.setRecalledBy(actor);
            b.setBlockReason(("Wycofanie partii — " + text).length() <= 255 ? "Wycofanie partii — " + text
                    : ("Wycofanie partii — " + text).substring(0, 255));
            b.refreshStatus();
        }
        batches.saveAll(locked.values());
        lowStock.check(company, locked.values().stream().map(b -> Map.entry(b.getOfferId(), b.getWarehouseId()))
                .collect(java.util.stream.Collectors.toSet()));

        List<AffectedOrder> affected = queries.recallAffected(locked.keySet());
        List<String> buyers = affected.stream().map(AffectedOrder::buyerCompanyId).filter(Objects::nonNull)
                .distinct().map(UUID::toString).toList();
        Map<UUID, Warehouse> wh = refs.warehouses(company);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stockItemId", root.getId());   // vault 34 §10 name of the batch row
        payload.put("batchId", root.getId());
        payload.put("batchNumber", root.getBatchNo());
        payload.put("offerId", root.getOfferId());
        payload.put("sellerCompanyId", company);
        payload.put("warehouseId", root.getWarehouseId());
        payload.put("reason", text);
        payload.put("recalledAt", now.toString());
        payload.put("recalledBatchIds", locked.keySet().stream().map(UUID::toString).toList());
        payload.put("affectedOrders", affected.stream().map(a -> a.orderId().toString()).toList());
        payload.put("affectedOrderNumbers", affected.stream().map(AffectedOrder::orderNo).filter(Objects::nonNull)
                .toList());
        payload.put("affectedBuyerCompanyIds", buyers);
        events.emit("Offer", root.getOfferId(), BATCH_RECALLED, payload);

        return new BatchRecallView(root.getId().toString(), root.getBatchNo(), root.getOfferId().toString(),
                root.getStatus(), text, now.toString(),
                locked.values().stream().map(b -> new RecalledBatch(b.getId().toString(), b.getBatchNo(),
                        wh.get(b.getWarehouseId()) == null ? "" : wh.get(b.getWarehouseId()).getCode(), b.getOnHand(),
                        b.getReserved(), b.getBlocked())).toList(),
                affected.stream().map(a -> new RecallAffectedOrder(a.orderId().toString(), a.orderNo(),
                        a.buyerCompanyId() == null ? null : a.buyerCompanyId().toString(), a.buyerName(), a.issued(),
                        a.reserved())).toList(),
                buyers);
    }
}
