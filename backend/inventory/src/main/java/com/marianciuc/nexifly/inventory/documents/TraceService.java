package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.BatchTrace;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.BatchTraceNode;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.OrderTrace;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.OrderTraceLine;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceAdjustment;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceDocument;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceIssue;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceMovement;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceReservation;
import com.marianciuc.nexifly.inventory.documents.LedgerDtos.TraceTransfer;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.documents.TraceQueries.Link;
import com.marianciuc.nexifly.inventory.documents.TraceQueries.OpenReservation;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

/**
 * Batch traceability (vault note 34 §8, T-WMS-07): FORWARD — receipt → batch card → reservations → WZ issues per
 * order with the shipments that took them → MM moves into other warehouses (recursively, depth ≤ 5) → write-offs;
 * BACKWARD — batch ← MM source batches ← … ← PZ; order backward trace — batches, PZ, supplier and cost behind an
 * order. Delivery status / PoD is not duplicated here: the UI asks logistic by shipment id.
 *
 * <p>Ownership: the caller's company (foreign → 404). PLATFORM_MODERATOR may read any batch for disputes; the
 * cost fields are then cut by {@code CostFieldsAdvice} (quantities only).
 */
@Service
public class TraceService {

    public static final int MAX_DEPTH = 5;
    static final String MODERATOR = "PLATFORM_MODERATOR";
    private static final Set<String> ADJUSTMENT_TYPES = Set.of("RW", "PW", "INW");

    private final BatchRepository batches;
    private final BatchMovementRepository movements;
    private final StockDocumentRepository docs;
    private final StockRefs refs;
    private final TraceQueries queries;

    public TraceService(BatchRepository batches, BatchMovementRepository movements, StockDocumentRepository docs,
                        StockRefs refs, TraceQueries queries) {
        this.batches = batches;
        this.movements = movements;
        this.docs = docs;
        this.refs = refs;
        this.queries = queries;
    }

    // =================================================================== batch → forward / backward

    @Transactional(readOnly = true)
    public BatchTrace batchTrace(String idOrNumber, String rawDirection) {
        boolean forward = direction(rawDirection);
        Batch batch = findBatch(idOrNumber);
        Context ctx = new Context();
        BatchTraceNode node = node(batch, forward, 1, new HashSet<>(), ctx);
        return new BatchTrace(forward ? "FORWARD" : "BACKWARD", MAX_DEPTH, node);
    }

    static boolean direction(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "FORWARD" -> true;
            case "BACKWARD" -> false;
            default -> throw new BadRequestException("direction must be FORWARD or BACKWARD");
        };
    }

    private BatchTraceNode node(Batch b, boolean forward, int depth, Set<UUID> visited, Context ctx) {
        visited.add(b.getId());
        List<BatchMovement> card = movements.findByBatchIdOrderByAtAsc(b.getId());
        Map<UUID, Warehouse> wh = ctx.warehouses(b.getSellerCompanyId());
        ProductInfo p = ctx.product(b.getOfferId());

        List<TraceReservation> reservations = List.of();
        List<TraceIssue> issues = List.of();
        if (forward) {
            reservations = queries.openReservations(List.of(b.getId())).stream()
                    .map(r -> new TraceReservation(r.reservationId().toString(), str(r.orderId()), r.orderNo(),
                            r.status(), r.quantity()))
                    .toList();
            issues = issues(card);
        }
        List<TraceAdjustment> adjustments = card.stream()
                .filter(m -> ADJUSTMENT_TYPES.contains(m.getDocumentType()) && m.getQuantity() != 0)
                .map(m -> new TraceAdjustment(m.getDocumentNo(), m.getDocumentType(), m.getQuantity(),
                        m.getAt().toString(), blankToNull(m.getTarget())))
                .toList();
        List<TraceTransfer> transfers = new ArrayList<>();
        for (Link link : forward ? queries.movedInto(b.getId()) : queries.movedFrom(b.getId())) {
            Batch other = batches.findById(link.batchId()).orElse(null);
            if (other == null || !other.getSellerCompanyId().equals(b.getSellerCompanyId())) {
                continue;
            }
            boolean cycle = visited.contains(other.getId());
            boolean deeper = depth < MAX_DEPTH && !cycle;
            BatchTraceNode child = deeper ? node(other, forward, depth + 1, visited, ctx) : null;
            Map<UUID, Warehouse> otherWh = ctx.warehouses(other.getSellerCompanyId());
            String here = code(wh.get(b.getWarehouseId()));
            String there = code(otherWh.get(other.getWarehouseId()));
            transfers.add(new TraceTransfer(link.documentNo(), forward ? here : there, forward ? there : here,
                    link.quantity(), link.at().toString(), child, deeper ? null : Boolean.TRUE));
        }
        return new BatchTraceNode(b.getId().toString(), b.getBatchNo(), b.getOfferId().toString(),
                p == null ? "" : p.name(), p == null ? null : p.gtin(), code(wh.get(b.getWarehouseId())),
                b.getReceivedAt() == null ? null : b.getReceivedAt().toString(),
                b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), b.getReceived(), b.getOnHand(),
                b.getReserved(), b.getBlocked(), Dec.money(b.getUnitCost()), b.getStatus(), receipt(b, card),
                card.stream().map(TraceService::movement).toList(), reservations, issues, adjustments,
                transfers);
    }

    private List<TraceIssue> issues(List<BatchMovement> card) {
        List<BatchMovement> wz = card.stream().filter(m -> "WZ".equals(m.getDocumentType()) && m.getQuantity() < 0)
                .toList();
        if (wz.isEmpty()) {
            return List.of();
        }
        Set<UUID> orderIds = wz.stream().map(BatchMovement::getOrderId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, Set<UUID>> shipments = queries.shipments(orderIds);
        Map<UUID, String> buyers = queries.buyerNames(orderIds);
        Map<String, List<BatchMovement>> byOrder = wz.stream().collect(Collectors.groupingBy(
                m -> m.getOrderId() != null ? m.getOrderId().toString()
                        : m.getOrderNo() != null ? m.getOrderNo() : m.getDocumentNo(),
                LinkedHashMap::new, Collectors.toList()));
        List<TraceIssue> out = new ArrayList<>();
        for (List<BatchMovement> group : byOrder.values()) {
            BatchMovement first = group.getFirst();
            UUID orderId = first.getOrderId();
            String buyer = first.getBuyerName() != null ? first.getBuyerName()
                    : orderId == null ? null : buyers.get(orderId);
            List<String> ships = orderId == null ? List.of()
                    : shipments.getOrDefault(orderId, Set.of()).stream().map(UUID::toString).toList();
            Boolean delivered = group.stream().allMatch(m -> m.getDelivered() == null) ? null
                    : group.stream().allMatch(m -> Boolean.TRUE.equals(m.getDelivered()));
            out.add(new TraceIssue(str(orderId), first.getOrderNo(), str(first.getBuyerCompanyId()), buyer,
                    group.stream().map(BatchMovement::getDocumentNo).distinct().toList(), ships,
                    group.stream().mapToInt(m -> -m.getQuantity()).sum(), group.getLast().getAt().toString(),
                    delivered));
        }
        return out;
    }

    private TraceDocument receipt(Batch b, List<BatchMovement> card) {
        if (b.getReceiptNo() == null || b.getReceiptNo().isBlank()) {
            return null;
        }
        Optional<BatchMovement> first = card.stream().filter(m -> m.getQuantity() > 0
                && b.getReceiptNo().equals(m.getDocumentNo())).findFirst();
        Optional<StockDocument> doc = docs.findByOwnerCompanyIdAndNumber(b.getSellerCompanyId(), b.getReceiptNo());
        String type = doc.map(StockDocument::getType)
                .orElse(first.map(BatchMovement::getDocumentType).orElse(prefix(b.getReceiptNo())));
        BigDecimal cost = first.map(BatchMovement::getUnitCost).orElse(b.getUnitCost());
        return new TraceDocument(doc.map(d -> d.getId().toString()).orElse(null), b.getReceiptNo(), type,
                blankToNull(b.getSupplierName()), b.getReceivedAt() == null ? null : b.getReceivedAt().toString(),
                first.map(BatchMovement::getQuantity).orElse(b.getReceived()), Dec.money(cost));
    }

    // =================================================================== order → backward

    @Transactional(readOnly = true)
    public OrderTrace orderTrace(String orderRef) {
        boolean moderator = Caller.hasRole(MODERATOR);
        UUID company = Caller.companyId();
        UUID scope = moderator ? null : company;
        UUID orderId = Ids.uuidOrNull(orderRef);
        if (orderId == null && orderRef != null && !orderRef.isBlank()) {
            orderId = queries.orderIdByNumber(orderRef.trim(), scope);
        }
        if (orderId == null) {
            throw new NotFoundException("Order not found");
        }
        List<BatchMovement> issued = movements.findByOrderId(orderId).stream()
                .filter(m -> "WZ".equals(m.getDocumentType()) && m.getQuantity() < 0).toList();
        List<OpenReservation> reserved = queries.openReservationsOfOrder(orderId, scope);
        Set<UUID> batchIds = new LinkedHashSet<>();
        issued.forEach(m -> batchIds.add(m.getBatchId()));
        reserved.forEach(r -> batchIds.add(r.batchId()));
        Map<UUID, Batch> owned = batches.findAllById(batchIds).stream()
                .filter(b -> scope == null || scope.equals(b.getSellerCompanyId()))
                .collect(Collectors.toMap(Batch::getId, b -> b));
        if (owned.isEmpty()) {
            throw new NotFoundException("Order not found");
        }
        Context ctx = new Context();
        Map<UUID, Set<UUID>> shipments = queries.shipments(List.of(orderId));
        List<String> ships = shipments.getOrDefault(orderId, Set.of()).stream().map(UUID::toString).toList();
        String orderNo = issued.stream().map(BatchMovement::getOrderNo).filter(Objects::nonNull).findFirst()
                .orElse(reserved.stream().map(OpenReservation::orderNo).filter(Objects::nonNull).findFirst().orElse(null));
        String buyer = issued.stream().map(BatchMovement::getBuyerName).filter(Objects::nonNull).findFirst()
                .orElse(queries.buyerNames(List.of(orderId)).get(orderId));

        List<OrderTraceLine> lines = new ArrayList<>();
        for (UUID batchId : batchIds) {
            Batch b = owned.get(batchId);
            if (b == null) {
                continue;
            }
            List<BatchMovement> mine = issued.stream().filter(m -> m.getBatchId().equals(batchId)).toList();
            int issuedQty = mine.stream().mapToInt(m -> -m.getQuantity()).sum();
            int reservedQty = reserved.stream().filter(r -> r.batchId().equals(batchId))
                    .mapToInt(OpenReservation::quantity).sum();
            BigDecimal cost = mine.isEmpty() ? b.getUnitCost() : mine.getFirst().getUnitCost();
            ProductInfo p = ctx.product(b.getOfferId());
            List<BatchMovement> card = movements.findByBatchIdOrderByAtAsc(b.getId());
            Set<UUID> visited = new HashSet<>(Set.of(b.getId()));
            List<TraceTransfer> origin = new ArrayList<>();
            Map<UUID, Warehouse> wh = ctx.warehouses(b.getSellerCompanyId());
            for (Link link : queries.movedFrom(b.getId())) {
                Batch src = batches.findById(link.batchId()).orElse(null);
                if (src == null || !src.getSellerCompanyId().equals(b.getSellerCompanyId())) {
                    continue;
                }
                origin.add(new TraceTransfer(link.documentNo(), code(wh.get(src.getWarehouseId())),
                        code(wh.get(b.getWarehouseId())), link.quantity(), link.at().toString(),
                        node(src, false, 2, visited, ctx), null));
            }
            lines.add(new OrderTraceLine(b.getId().toString(), b.getBatchNo(), b.getOfferId().toString(),
                    p == null ? "" : p.name(), p == null ? null : p.gtin(), code(wh.get(b.getWarehouseId())),
                    b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), issuedQty, reservedQty,
                    mine.isEmpty() ? null : mine.getLast().getAt().toString(), Dec.money(cost),
                    mine.stream().map(BatchMovement::getDocumentNo).distinct().toList(),
                    issuedQty > 0 ? ships : List.of(), receipt(b, card), blankToNull(b.getSupplierName()), origin));
        }
        lines.sort(Comparator.comparing(OrderTraceLine::productName).thenComparing(OrderTraceLine::batchNo));
        return new OrderTrace(orderId.toString(), orderNo, buyer, lines);
    }

    // =================================================================== helpers

    private Batch findBatch(String idOrNumber) {
        UUID company = Caller.companyId();
        boolean moderator = Caller.hasRole(MODERATOR);
        UUID id = Ids.uuidOrNull(idOrNumber);
        Optional<Batch> found = id != null
                ? batches.findById(id).filter(b -> moderator || company.equals(b.getSellerCompanyId()))
                : batches.findBySellerCompanyId(company).stream()
                .filter(b -> b.getBatchNo().equals(idOrNumber))
                .max(Comparator.comparing(Batch::getReceivedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
        return found.orElseThrow(() -> new NotFoundException("Batch not found"));
    }

    static TraceMovement movement(BatchMovement m) {
        return new TraceMovement(m.getId().toString(), m.getAt().toString(), m.getDocumentNo(), m.getDocumentType(),
                blankToNull(m.getTarget()), m.getQuantity(), m.getBalanceAfter(), Dec.money(m.getUnitCost()),
                str(m.getOrderId()), m.getOrderNo(), str(m.getBuyerCompanyId()), m.getBuyerName(), m.getDelivered());
    }

    static String prefix(String number) {
        int slash = number.indexOf('/');
        return slash > 0 ? number.substring(0, slash) : null;
    }

    private static String code(Warehouse w) {
        return w == null ? "" : w.getCode();
    }

    private static String str(UUID id) {
        return id == null ? null : id.toString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** Per-request caches of reference data. */
    private final class Context {
        private final Map<UUID, Map<UUID, Warehouse>> warehouses = new HashMap<>();
        private final Map<UUID, ProductInfo> products = new HashMap<>();

        Map<UUID, Warehouse> warehouses(UUID company) {
            return warehouses.computeIfAbsent(company, refs::warehouses);
        }

        ProductInfo product(UUID offerId) {
            if (!products.containsKey(offerId)) {
                products.putAll(refs.products(List.of(offerId)));
                products.putIfAbsent(offerId, null);
            }
            return products.get(offerId);
        }
    }
}
