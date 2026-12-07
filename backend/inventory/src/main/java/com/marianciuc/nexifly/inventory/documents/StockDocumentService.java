package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.documents.Costing.CostIn;
import com.marianciuc.nexifly.inventory.documents.Costing.LineIn;
import com.marianciuc.nexifly.inventory.documents.Costing.LineOut;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.AutoCreated;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.CostCorrection;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.RelatedDocument;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocCost;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocLineInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocLineView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentDetailView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentView;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Booking;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Locked;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Receipt;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchMovement;
import com.marianciuc.nexifly.inventory.stock.BatchMovementRepository;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.product.UnitService;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

import tools.jackson.core.type.TypeReference;

/**
 * Stock documents PZ/PZK/WZ/MM/RW/PW (vault 34 §4–5, frontend {@code warehouse/documents.ts}): drafts, posting
 * (numbering + batch effects + batch card + outbox in one transaction), storno, journal and detail with related documents.
 */
@Service
public class StockDocumentService {

    static final Set<String> FORM_TYPES = Set.of("PZ", "PZK", "WZ", "MM", "RW", "PW");
    static final Set<String> APPROVE_TYPES = Set.of("PZK", "RW", "PW");
    static final List<String> WRITE_ROLES = List.of("WAREHOUSE_OPERATOR", "WAREHOUSE_SUPERVISOR");
    /** The roles of {@code Roles.PRODUCT_WRITE}. */
    static final List<String> PRODUCT_WRITE_ROLES = List.of("COMPANY_ADMIN", "WAREHOUSE_SUPERVISOR");
    static final List<String> APPROVE_ROLES = List.of("WAREHOUSE_SUPERVISOR", "COMPANY_FINANCE");
    static final Set<String> COST_KINDS = Set.of("TRANSPORT", "CUSTOMS", "INSURANCE", "OTHER");

    /** „Kontrahent / cel” of RW / PW rows (same Polish copy as the frontend). */
    static final Map<String, String> REASON_TEXT = Map.of(
            "DAMAGE", "uszkodzenie",
            "EXPIRED", "przeterminowanie",
            "INTERNAL_USE", "zużycie wewnętrzne",
            "SAMPLES", "próbki dla klientów",
            "PRODUCTION_RETURN", "zwrot z produkcji",
            "SURPLUS", "nadwyżka",
            "REPACK", "przepakowanie");

    private static final TypeReference<List<StockDocCost>> COSTS = new TypeReference<>() {
    };
    private static final TypeReference<CostCorrection> CORRECTION = new TypeReference<>() {
    };

    private final StockDocumentRepository docs;
    private final StockDocumentLineRepository lines;
    private final BatchRepository batches;
    private final BatchMovementRepository movements;
    private final StockQueries queries;
    private final StockLedger ledger;
    private final StockRefs refs;
    private final DocumentSequences sequences;
    private final StockEvents events;
    private final UnitService units;
    private final LowStockMonitor lowStock;
    private final Clock clock;

    public StockDocumentService(StockDocumentRepository docs, StockDocumentLineRepository lines,
                                BatchRepository batches, BatchMovementRepository movements, StockQueries queries,
                                StockLedger ledger, StockRefs refs, DocumentSequences sequences, StockEvents events,
                                UnitService units, LowStockMonitor lowStock, Clock clock) {
        this.docs = docs;
        this.lines = lines;
        this.batches = batches;
        this.movements = movements;
        this.queries = queries;
        this.ledger = ledger;
        this.refs = refs;
        this.sequences = sequences;
        this.events = events;
        this.units = units;
        this.lowStock = lowStock;
        this.clock = clock;
    }

    // =================================================================== reads

    @Transactional(readOnly = true)
    public List<StockDocumentView> list() {
        UUID company = Caller.companyId();
        List<StockDocument> all = docs.findByOwnerCompanyId(company);
        Map<UUID, List<StockDocumentLine>> byDoc = all.isEmpty() ? Map.of()
                : lines.findByDocumentIdInOrderByLineNo(all.stream().map(StockDocument::getId).toList()).stream()
                .collect(Collectors.groupingBy(StockDocumentLine::getDocumentId));
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        return all.stream()
                .sorted(Comparator.comparing(StockDocumentService::sortKey).reversed()
                        .thenComparing(d -> d.getId().toString(), Comparator.reverseOrder()))
                .map(d -> view(d, byDoc.getOrDefault(d.getId(), List.of()), wh))
                .toList();
    }

    @Transactional(readOnly = true)
    public StockDocumentDetailView get(String idOrNumber) {
        UUID company = Caller.companyId();
        StockDocument doc = find(company, idOrNumber);
        List<StockDocumentLine> docLines = lines.findByDocumentIdOrderByLineNo(doc.getId());
        StockDocumentView view = view(doc, docLines, refs.warehouses(company));
        return StockDocumentDetailView.of(view, related(company, doc, docLines));
    }

    // =================================================================== drafts

    /** SCR-307.03 „Zapisz szkic”: upsert of a DRAFT (no stock effects, no number). */
    @Transactional
    public StockDocumentView saveDraft(StockDocInput in) {
        return saveDraft(in, null);
    }

    /** The order a WZ / PZ draft belongs to; the only way to set the link columns of a document. */
    public record TradeLink(UUID counterpartyId, UUID salesOrderId, UUID purchaseOrderId, String orderNo) {
    }

    /**
     * {@link #saveDraft} for the {@code trade} package: also writes the order link of the document (counterparty,
     * sales or purchase order, order number). Precondition: the caller has authorised itself (no role check here).
     */
    @Transactional
    public StockDocumentView saveDraftLinked(StockDocInput in, TradeLink link) {
        if (link == null || (link.salesOrderId() == null) == (link.purchaseOrderId() == null)) {
            throw invalid("A trade link names exactly one of the sales and the purchase order",
                    Map.of("reason", "tradeLink"));
        }
        return saveDraft(in, link);
    }

    private StockDocumentView saveDraft(StockDocInput in, TradeLink link) {
        UUID company = Caller.companyId();
        String type = type(in);
        Warehouse wh = warehouse(company, in.warehouseCode());
        StockDocument doc = in.id() == null || in.id().isBlank() ? newDocument(company) : lockDraft(company, in.id());
        if (link != null) {
            doc.setCounterpartyId(link.counterpartyId());
            doc.setSalesOrderId(link.salesOrderId());
            doc.setPurchaseOrderId(link.purchaseOrderId());
            doc.setTradeOrderNo(link.orderNo());
        }
        fill(doc, in, type, wh, company, false);
        List<StockDocumentLine> docLines;
        if ("PZK".equals(type)) {
            docLines = correctionDraft(company, doc, in);
        } else {
            docLines = inputLines(doc, in, false);
            resolveOffersLeniently(company, docLines);
        }
        tradePorts(doc, port -> port.beforeSave(doc, docLines));
        docs.save(doc);
        replaceLines(doc, docLines);
        return view(doc, docLines, refs.warehouses(company));
    }

    // =================================================================== posting

    /** DLG-307.01 „Zatwierdź”: numbers the document, makes it immutable and books the stock effects. */
    @Transactional
    public StockDocumentView post(StockDocInput in) {
        return doPost(in, StockDocumentService::requireRole, false);
    }

    /**
     * Posts the PW of an opening-stock import. The authority is the product-writer role of the import endpoint
     * ({@code Roles.PRODUCT_WRITE}: COMPANY_ADMIN or WAREHOUSE_SUPERVISOR; the owner of a company that has just
     * signed up is a COMPANY_ADMIN, who may not post a PW by hand), checked here as well as by the controller.
     * Everything else - numbering, costing, movements, events, plan usage - is that of {@link #post}.
     */
    @Transactional
    public StockDocumentView postOpeningBalance(StockDocInput in) {
        if (PRODUCT_WRITE_ROLES.stream().noneMatch(Caller::hasRole)) {
            throw new ForbiddenException("STOCK_DOCUMENT_FORBIDDEN", "Opening balance requires one of "
                    + PRODUCT_WRITE_ROLES);
        }
        if (!"PW".equals(type(in))) {
            throw invalid("Opening balance is a PW", Map.of("reason", "type"));
        }
        return doPost(in, t -> {
        }, true);
    }

    private StockDocumentView doPost(StockDocInput in, java.util.function.Consumer<String> authority,
                                     boolean openingBalance) {
        UUID company = Caller.companyId();
        String type = type(in);
        authority.accept(type);
        StockDocument doc = in.id() == null || in.id().isBlank() ? newDocument(company) : lockDraft(company, in.id());
        Warehouse wh = warehouse(company, in.warehouseCode());
        LocalDate date = date(in.date());
        checkPeriod(type, date);
        fill(doc, in, type, wh, company, true);
        doc.setOpeningBalance(openingBalance);
        Instant now = clock.instant();
        List<StockDocumentLine> docLines = switch (type) {
            case "PZ", "PW" -> postReceipt(company, doc, in, wh, now);
            case "WZ", "RW", "MM" -> postIssue(company, doc, in, wh, now);
            case "PZK" -> postCorrection(company, doc, in, wh, now);
            default -> throw invalid("Unsupported document type", Map.of("reason", "type"));
        };
        tradePorts(doc, port -> port.beforeSave(doc, docLines));
        doc.setStatus(StockDocument.POSTED);
        doc.setPostedAt(now);
        doc.setPostedBy(Caller.actor());
        docs.save(doc);
        replaceLines(doc, docLines);
        ledger.refreshOfferCosts(docLines.stream().map(StockDocumentLine::getOfferId).filter(Objects::nonNull).toList());
        tradePorts(doc, port -> port.onPosted(doc, docLines));
        return view(doc, docLines, refs.warehouses(company));
    }

    private List<StockDocumentLine> postReceipt(UUID company, StockDocument doc, StockDocInput in, Warehouse wh,
                                                Instant now) {
        List<StockDocumentLine> docLines = inputLines(doc, in, true);
        requireLines(docLines);
        List<ProductInfo> candidates = candidatesFor(company, docLines);
        Map<String, Map<UUID, String>> unitGtins = refs.unitGtins(company);
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            ProductInfo p = resolveProduct(candidates, unitGtins, l);
            applyProduct(l, p);
            convertToBase(l, p, unitGtins, true);
        }
        Locked locked = ledger.lockOffers(offerIds(docLines));
        String number = number(doc, wh);
        doc.setNumber(number);
        boolean pz = "PZ".equals(doc.getType());
        String supplier = pz ? blankToNull(doc.getSupplierName()) : null;
        String target = pz ? "przyjęcie od " + Objects.requireNonNullElse(supplier, "dostawcy")
                : "przychód wewnętrzny" + (doc.getReason() == null ? "" : " · " + reasonText(doc.getReason()));
        Booking booking = new Booking(number, doc.getType(), now, target,
                pz ? Objects.requireNonNullElse(supplier, "PZ") : "PW", doc.getCounterpartyId());
        List<LineOut> priced = Costing.priceLines(lineIns(docLines), pz ? costIns(doc) : List.of());
        applyPricing(docLines, priced); // quantities and prices are in base units now
        List<Map<String, Object>> eventLines = new ArrayList<>();
        Map<UUID, UUID> masters = refs.masterProductIds(offerIds(docLines));
        // after number(): the document counter (plan usage) serialises concurrent documents BEFORE the product
        // share locks are taken, exactly as the per-line locks did; locking earlier deadlocks two documents of
        // one product at refreshOfferCosts
        ledger.prepareReceipts(locked, company, wh.getId(), offerIds(docLines));
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            BigDecimal unitCost = priced.get(i).exactUnitCost();
            Batch batch = ledger.receive(locked, new Receipt(company, l.getOfferId(), wh.getId(), l.getBatchNo(),
                    l.getExpiresAt(), l.getLocationCode(), l.getQuantity(), unitCost, number,
                    supplier == null ? "przychód wewnętrzny" : supplier), booking);
            l.setBatchId(batch.getId());
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("offerId", l.getOfferId());
            line.put("masterProductId", masters.get(l.getOfferId()));
            line.put("batchNumber", l.getBatchNo());
            line.put("expiryDate", l.getExpiresAt() == null ? null : l.getExpiresAt().toString());
            line.put("qty", l.getQuantity());
            line.put("unitCostNet", unitCost.toPlainString());
            eventLines.add(line);
            if (pz) {
                Map<String, Object> received = new LinkedHashMap<>();
                received.put("warehouseId", wh.getId());
                received.put("productId", l.getOfferId()); // = offerId (vault 06 §4 name)
                received.put("offerId", l.getOfferId());   // vault 34 §10: keyed and identified by offerId
                received.put("batchNumber", l.getBatchNo());
                received.put("qty", l.getQuantity());
                received.put("expiryDate", l.getExpiresAt() == null ? null : l.getExpiresAt().toString());
                received.put("documentId", doc.getId());
                received.put("unitCostNet", unitCost.toPlainString());
                events.emit("Offer", l.getOfferId(), StockEvents.STOCK_RECEIVED, received);
            }
        }
        ledger.finishReceipts(company, locked); // low-stock check once per pair, after every line
        doc.setValue(Costing.fromGr(Costing.totalGr(lineIns(docLines), pz ? costIns(doc) : List.of())));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", doc.getId());
        payload.put("number", number);
        payload.put("warehouseId", wh.getId());
        payload.put("ownerCompanyId", company);
        payload.put("postedAt", now.toString());
        if (pz) {
            payload.put("lines", eventLines);
            payload.put("totalValueNet", Dec.money(doc.getValue()));
            events.emit("StockDocument", doc.getId(), StockEvents.GOODS_RECEIPT_POSTED, payload);
        } else {
            payload.put("type", "PW");
            payload.put("reason", doc.getReason());
            payload.put("lines", eventLines);
            payload.put("valueNet", Dec.money(doc.getValue()));
            events.emit("StockDocument", doc.getId(), StockEvents.STOCK_ADJUSTED, payload);
        }
        return docLines;
    }

    /** When every line names its product, only those products are loaded instead of the whole catalogue. */
    private List<ProductInfo> candidatesFor(UUID company, List<StockDocumentLine> docLines) {
        if (!docLines.stream().allMatch(l -> requestedProduct(l) != null)) {
            return refs.companyProducts(company);
        }
        return refs.activeProducts(company, docLines.stream().map(StockDocumentService::requestedProduct)
                .collect(Collectors.toSet()));
    }

    /** Refused issues (port implemented in {@code mixup}); setter injection keeps the constructor text unchanged. */
    private IssueRefusals refusals;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRefusals(IssueRefusals refusals) {
        this.refusals = refusals;
    }

    private List<StockDocumentLine> postIssue(UUID company, StockDocument doc, StockDocInput in, Warehouse wh,
                                              Instant now) {
        List<StockDocumentLine> docLines = inputLines(doc, in, true);
        requireLines(docLines);
        boolean mm = "MM".equals(doc.getType());
        Warehouse target = null;
        if (mm) {
            target = refs.ownWarehouse(company, in.targetWarehouseCode())
                    .filter(t -> !t.getId().equals(wh.getId()))
                    .orElseThrow(() -> invalid("Invalid target warehouse", Map.of("reason", "target")));
        }
        Set<UUID> typed = docLines.stream().map(StockDocumentService::requestedProduct).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!refs.ownProductIds(company, typed).containsAll(typed)) {
            throw productNotFound();
        }
        Set<String> numbers = docLines.stream().map(StockDocumentLine::getBatchNo).collect(Collectors.toSet());
        List<Object[]> keys = queries.batchKeys(company, wh.getId(), numbers);
        Locked locked = ledger.lockOffers(keys.stream().map(k -> (UUID) k[1]).collect(Collectors.toSet()));
        Map<UUID, ProductInfo> products = refs.products(keys.stream().map(k -> (UUID) k[1]).collect(Collectors.toSet()));
        Map<String, Map<UUID, String>> unitGtins = refs.unitGtins(company);
        Map<UUID, Integer> remaining = new HashMap<>();
        List<Batch> picked = new ArrayList<>();
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            UUID wanted = requestedProduct(l);
            List<Batch> candidates = keys.stream().filter(k -> l.getBatchNo().equals(k[2]))
                    .map(k -> locked.byId((UUID) k[0])).flatMap(Optional::stream)
                    .filter(b -> wanted == null || wanted.equals(b.getOfferId())).toList();
            if (candidates.isEmpty()) {
                throw rowInvalid(i + 1, "default", "Unknown batch " + l.getBatchNo()).get();
            }
            Batch batch = candidates.stream()
                    .filter(b -> products.containsKey(b.getOfferId())
                            && StockRefs.match(List.of(products.get(b.getOfferId())), unitGtins, l.getGtin(),
                            l.getProductName(), l.getShortName()).isPresent())
                    .findFirst().orElse(candidates.getFirst());
            convertToBase(l, products.get(batch.getOfferId()), unitGtins, false);
            if (batch.getOnHand() == 0 || "CONSUMED".equals(batch.getStatus())) {
                IssueRefusals.recordQuietly(refusals, company, wh.getId(), batch.getOfferId(), doc.getType(),
                        l.getQuantity(), 0);
                throw batchConsumed(i + 1, batch.getBatchNo());
            }
            int left = remaining.computeIfAbsent(batch.getId(), id -> batch.available());
            if (l.getQuantity() > left) {
                IssueRefusals.recordQuietly(refusals, company, wh.getId(), batch.getOfferId(), doc.getType(),
                        l.getQuantity(), left);
                throw rowInvalid(i + 1, "quantity", "Quantity above the available batch stock (" + left + ")").get();
            }
            remaining.put(batch.getId(), left - l.getQuantity());
            applyProduct(l, products.get(batch.getOfferId()));
            l.setBatchId(batch.getId());
            l.setPrice(batch.getUnitCost());
            if (l.getExpiresAt() == null) {
                l.setExpiresAt(batch.getExpiresAt());
            }
            picked.add(batch);
        }
        String number = number(doc, wh);
        doc.setNumber(number);
        String buyer = "WZ".equals(doc.getType()) && doc.getCounterpartyId() != null
                ? refs.counterpartyName(company, doc.getCounterpartyId()).orElse(null) : null;
        Booking out = new Booking(number, doc.getType(), now, doc.getCounterparty(),
                mm ? target.getCode() : doc.getType(), doc.getCounterpartyId(), buyer);
        Booking in2 = mm ? new Booking(number, "MM", now, doc.getCounterparty(), wh.getCode()) : null;
        List<Map<String, Object>> eventLines = new ArrayList<>();
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            Batch batch = picked.get(i);
            BigDecimal unitCost = batch.getUnitCost();
            ledger.issue(batch, l.getQuantity(), out);
            if (mm) {
                ledger.receive(locked, new Receipt(company, batch.getOfferId(), target.getId(), batch.getBatchNo(),
                        batch.getExpiresAt(), null, l.getQuantity(), unitCost, number, batch.getSupplierName()), in2);
            }
            Map<String, Object> line = new LinkedHashMap<>();
            line.put("offerId", batch.getOfferId());
            line.put("batchNumber", batch.getBatchNo());
            line.put("qty", -l.getQuantity());
            line.put("unitCostNet", unitCost.toPlainString());
            line.put("reason", doc.getReason());
            eventLines.add(line);
        }
        lowStock.check(company, picked.stream().map(b -> Map.entry(b.getOfferId(), wh.getId()))
                .collect(Collectors.toSet()));
        List<LineOut> priced = Costing.priceLines(lineIns(docLines), List.of());
        applyPricing(docLines, priced);
        doc.setValue(Costing.fromGr(Costing.totalGr(lineIns(docLines), List.of())));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", doc.getId());
        payload.put("number", number);
        payload.put("type", doc.getType());
        payload.put("warehouseId", wh.getId());
        if (mm) {
            payload.put("targetWarehouseId", target.getId());
        }
        payload.put("lines", eventLines);
        payload.put("valueNet", Dec.money(doc.getValue()));
        events.emit("StockDocument", doc.getId(), StockEvents.STOCK_ADJUSTED, payload);
        return docLines;
    }

    private List<StockDocumentLine> postCorrection(UUID company, StockDocument doc, StockDocInput in, Warehouse wh,
                                                   Instant now) {
        CorrectionPlan plan = correctionPlan(company, in).orElseThrow(
                () -> invalid("Invalid correction", Map.of("reason", "correction")));
        if (plan.amountGr() == 0) {
            throw invalid("Invalid correction", Map.of("reason", "correction"));
        }
        Locked locked = ledger.lockOffers(offerIds(plan.pzLines()));
        String number = number(doc, wh);
        doc.setNumber(number);
        Booking booking = new Booking(number, "PZK", now, "korekta do " + plan.pz().getNumber(), "PZK");
        List<StockDocumentLine> docLines = correctionLines(doc, plan);
        for (int i = 0; i < plan.pzLines().size(); i++) {
            StockDocumentLine pzLine = plan.pzLines().get(i);
            long part = plan.parts()[i];
            if (pzLine.getBatchId() == null || pzLine.getQuantity() <= 0) {
                continue;
            }
            Batch batch = locked.byId(pzLine.getBatchId()).orElse(null);
            if (batch == null) {
                continue;
            }
            BigDecimal perUnit = perUnit(part, pzLine.getQuantity());
            ledger.revalue(batch, batch.getUnitCost().add(perUnit), booking);
            batch.setCostCorrections(batch.getCostCorrections() + 1);
            batch.setPendingCostDelta(null);
            emitCostAdjusted(doc, plan.pz(), batch, perUnit, part, pzLine.getQuantity());
        }
        doc.setValue(Costing.fromGr(plan.amountGr()));
        return docLines;
    }

    private void emitCostAdjusted(StockDocument doc, StockDocument pz, Batch batch, BigDecimal perUnit, long partGr,
                                  int receivedQty) {
        List<BatchMovement> issues = movements.findByBatchIdOrderByAtAsc(batch.getId()).stream()
                .filter(m -> "WZ".equals(m.getDocumentType()) && m.getQuantity() < 0).toList();
        int consumed = issues.stream().mapToInt(m -> -m.getQuantity()).sum();
        long issuedPartGr = Costing.round(BigDecimal.valueOf(partGr).multiply(BigDecimal.valueOf(consumed))
                .divide(BigDecimal.valueOf(receivedQty), 10, RoundingMode.HALF_EVEN));
        List<Map<String, Object>> shares = issues.stream().filter(m -> m.getOrderNo() != null || m.getOrderId() != null)
                .map(m -> {
                    Map<String, Object> share = new LinkedHashMap<>();
                    share.put("orderId", m.getOrderId());
                    share.put("orderNo", m.getOrderNo());
                    share.put("qty", -m.getQuantity());
                    return share;
                }).toList();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", doc.getId());
        payload.put("number", doc.getNumber());
        payload.put("refDocNo", pz.getNumber());
        payload.put("offerId", batch.getOfferId());
        payload.put("batchNumber", batch.getBatchNo());
        payload.put("deltaUnitCostNet", perUnit.toPlainString());
        payload.put("consumedQty", consumed);
        payload.put("cogsAdjustmentNet", Costing.fromGr(issuedPartGr).toPlainString());
        payload.put("orderShares", shares);
        events.emit("StockDocument", doc.getId(), StockEvents.COST_ADJUSTED, payload);
    }

    // =================================================================== cancel / storno

    /** SCR-310.02 „Storno”: a draft is dropped; a posted document is reversed and stays in the journal as CANCELLED. */
    @Transactional
    public void cancel(String idOrNumber, String reason) {
        UUID company = Caller.companyId();
        StockDocument doc = lock(company, idOrNumber);
        if (StockDocument.CANCELLED.equals(doc.getStatus())) {
            throw new ConflictException("STOCK_DOCUMENT_INVALID_TRANSITION", "Document is already cancelled");
        }
        List<StockDocumentLine> docLines = lines.findByDocumentIdOrderByLineNo(doc.getId());
        boolean reversed = false;
        if (doc.isPosted()) {
            if (APPROVE_ROLES.stream().noneMatch(Caller::hasRole)) {
                throw new ForbiddenException("STOCK_DOCUMENT_FORBIDDEN", "Reversal requires a warehouse supervisor");
            }
            reverse(company, doc, docLines, reason);
            reversed = true;
        } else if ("PZK".equals(doc.getType())) {
            clearPendingDeltas(company, doc.getRefDocNo());
        }
        doc.setStatus(StockDocument.CANCELLED);
        doc.setCancelledAt(clock.instant());
        doc.setCancelledBy(Caller.actor());
        doc.setCancelReason(blankToNull(reason));
        docs.save(doc);
        if (reversed) {
            // after the status change: the port recomputes from posted, non-reversed documents
            tradePorts(doc, port -> port.onReversed(doc, docLines));
        }
    }

    private void reverse(UUID company, StockDocument doc, List<StockDocumentLine> docLines, String reason) {
        if ("INW".equals(doc.getType())) {
            throw new ConflictException("STOCK_DOCUMENT_INVALID_TRANSITION",
                    "A posted stocktake is corrected with a new stocktake, not reversed");
        }
        Locked locked = ledger.lockOffers(offerIds(docLines));
        Set<Map.Entry<UUID, UUID>> touched = new LinkedHashSet<>();
        Booking booking = new Booking(doc.getNumber(), doc.getType(), clock.instant(),
                "storno " + doc.getNumber() + (blankToNull(reason) == null ? "" : " · " + reason.trim()), "storno",
                doc.getCounterpartyId());
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            if (l.getBatchId() == null) {
                continue;
            }
            Batch batch = locked.byId(l.getBatchId()).orElse(null);
            if (batch == null) {
                continue;
            }
            touched.add(Map.entry(batch.getOfferId(), batch.getWarehouseId()));
            if ("MM".equals(doc.getType()) && doc.getTargetWarehouseId() != null) {
                touched.add(Map.entry(batch.getOfferId(), doc.getTargetWarehouseId()));
            }
            switch (doc.getType()) {
                case "PZ", "PW" -> {
                    if (batch.available() < l.getQuantity()) {
                        throw batchConsumed(i + 1, batch.getBatchNo());
                    }
                    ledger.adjust(batch, -l.getQuantity(), booking, true);
                }
                case "WZ", "RW" -> ledger.adjust(batch, l.getQuantity(), booking, false);
                case "MM" -> {
                    Batch moved = locked.byKey(doc.getTargetWarehouseId(), batch.getOfferId(), batch.getBatchNo())
                            .orElseThrow(() -> batchConsumed(0, batch.getBatchNo()));
                    if (moved.available() < l.getQuantity()) {
                        throw batchConsumed(docLines.indexOf(l) + 1, batch.getBatchNo());
                    }
                    ledger.adjust(moved, -l.getQuantity(), booking, true);
                    ledger.adjust(batch, l.getQuantity(), booking, false);
                }
                case "PZK" -> {
                    BigDecimal perUnit = perUnit(Costing.toGr(l.getAllocated()), l.getQuantity());
                    ledger.revalue(batch, batch.getUnitCost().subtract(perUnit).max(BigDecimal.ZERO), booking);
                    batch.setCostCorrections(Math.max(0, batch.getCostCorrections() - 1));
                    StockDocument pz = docs.findByOwnerCompanyIdAndNumber(company, doc.getRefDocNo()).orElse(doc);
                    emitCostAdjusted(doc, pz, batch, perUnit.negate(), -Costing.toGr(l.getAllocated()), l.getQuantity());
                }
                default -> {
                }
            }
        }
        lowStock.check(company, touched); // once per pair, after every line of the reversal
        if (!"PZK".equals(doc.getType())) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("documentId", doc.getId());
            payload.put("number", doc.getNumber());
            payload.put("type", doc.getType());
            payload.put("reversal", true);
            payload.put("warehouseId", doc.getWarehouseId());
            payload.put("lines", docLines.stream().map(l -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("offerId", l.getOfferId());
                m.put("batchNumber", l.getBatchNo());
                m.put("qty", ("PZ".equals(doc.getType()) || "PW".equals(doc.getType()) ? -1 : 1) * l.getQuantity());
                m.put("unitCostNet", l.getUnitCost().toPlainString());
                return m;
            }).toList());
            payload.put("valueNet", Dec.money(doc.getValue()));
            events.emit("StockDocument", doc.getId(), StockEvents.STOCK_ADJUSTED, payload);
        }
        ledger.refreshOfferCosts(offerIds(docLines));
    }

    // =================================================================== initial stock (new-product wizard)

    /** {@link com.marianciuc.nexifly.inventory.stock.InitialStockPort}: numbered PZ draft with one line. */
    @Transactional
    public String createInitialReceiptDraft(UUID sellerCompanyId, UUID offerId, UUID warehouseId, int quantity,
                                            String batchNo, LocalDate expiresAt, String location, BigDecimal unitCost) {
        Warehouse wh = refs.warehouses(sellerCompanyId).get(warehouseId);
        if (wh == null) {
            throw new NotFoundException("Warehouse not found");
        }
        ProductInfo p = refs.products(List.of(offerId)).get(offerId);
        if (p == null) {
            throw new NotFoundException("Offer not found");
        }
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        StockDocument doc = newDocument(sellerCompanyId);
        doc.setType("PZ");
        doc.setWarehouseId(wh.getId());
        doc.setDocDate(today);
        doc.setSupplierName("Stan początkowy");
        doc.setNote(location == null || location.isBlank() ? "Stan początkowy (kreator produktu)"
                : "Stan początkowy (kreator produktu) · lokalizacja " + location.trim());
        doc.setCounterparty("Stan początkowy");
        planUsage.countUserDocument(sellerCompanyId);
        doc.setNumber(sequences.next(wh.getId(), wh.getCode(), "PZ"));
        StockDocumentLine l = new StockDocumentLine();
        l.setId(UUID.randomUUID());
        l.setDocumentId(doc.getId());
        l.setLineNo(1);
        l.setLineKey("l1");
        l.setQuantity(quantity);
        l.setBatchNo(batchNo == null || batchNo.isBlank()
                ? "INIT-%02d%02d".formatted(today.getYear() % 100, today.getMonthValue()) : batchNo.trim());
        l.setExpiresAt(expiresAt);
        String place = blankToNull(location == null ? null : location.trim());
        if (place != null && place.length() > MAX_LOCATION) {
            throw invalid("Location is longer than " + MAX_LOCATION + " characters", Map.of("location", place.length()));
        }
        l.setLocationCode(place);
        l.setPrice(unitCost == null ? BigDecimal.ZERO : unitCost);
        applyProduct(l, p);
        l.setWeightKgPerUnit(p.weightKg());
        List<StockDocumentLine> docLines = List.of(l);
        applyPricing(docLines, Costing.priceLines(lineIns(docLines), List.of()));
        doc.setValue(Costing.fromGr(Costing.totalGr(lineIns(docLines), List.of())));
        docs.save(doc);
        replaceLines(doc, docLines);
        return doc.getNumber();
    }

    // =================================================================== PZK helpers

    record CorrectionPlan(StockDocument pz, List<StockDocumentLine> pzLines, long amountGr, String key, long[] parts) {
    }

    private Optional<CorrectionPlan> correctionPlan(UUID company, StockDocInput in) {
        if (in.refDocNo() == null || in.correction() == null) {
            return Optional.empty();
        }
        Optional<StockDocument> pz = docs.findByOwnerCompanyIdAndNumber(company, in.refDocNo().trim())
                .filter(d -> "PZ".equals(d.getType()) && d.isPosted());
        if (pz.isEmpty()) {
            return Optional.empty();
        }
        BigDecimal amount = Dec.parseOrNull(stripPlus(in.correction().amount()));
        if (amount == null) {
            return Optional.empty();
        }
        String key = Costing.KEY_VALUE.equals(in.correction().key()) ? Costing.KEY_VALUE : Costing.KEY_WEIGHT;
        List<StockDocumentLine> pzLines = lines.findByDocumentIdOrderByLineNo(pz.get().getId());
        long amountGr = Costing.toGr(amount);
        long[] parts = Costing.allocate(amountGr, Costing.keyWeights(lineIns(pzLines), key));
        return Optional.of(new CorrectionPlan(pz.get(), pzLines, amountGr, key, parts));
    }

    /** PZK lines = the corrected PZ's lines with the new unit cost; line value = allocated correction. */
    private List<StockDocumentLine> correctionLines(StockDocument doc, CorrectionPlan plan) {
        List<StockDocumentLine> out = new ArrayList<>();
        for (int i = 0; i < plan.pzLines().size(); i++) {
            StockDocumentLine src = plan.pzLines().get(i);
            long part = plan.parts()[i];
            StockDocumentLine l = new StockDocumentLine();
            l.setId(UUID.randomUUID());
            l.setDocumentId(doc.getId());
            l.setLineNo(i + 1);
            l.setLineKey(src.getLineKey());
            l.setOfferId(src.getOfferId());
            l.setBatchId(src.getBatchId());
            l.setProductName(src.getProductName());
            l.setShortName(src.getShortName());
            l.setGtin(src.getGtin());
            l.setUnit(src.getUnit());
            l.setBatchNo(src.getBatchNo());
            l.setExpiresAt(src.getExpiresAt());
            l.setLocationCode(src.getLocationCode());
            l.setQuantity(src.getQuantity());
            l.setEnteredQuantity(src.getEnteredQuantity());
            l.setEnteredUnit(src.getEnteredUnit());
            l.setEnteredPrice(src.getEnteredPrice());
            l.setPrice(src.getPrice());
            l.setWeightKgPerUnit(src.getWeightKgPerUnit());
            l.setAllocated(Costing.fromGr(part));
            l.setUnitCost(src.getQuantity() > 0
                    ? Costing.fromGr(Costing.round(BigDecimal.valueOf(Costing.toGr(src.getValue()) + part)
                    .divide(BigDecimal.valueOf(src.getQuantity()), 10, RoundingMode.HALF_EVEN)))
                    : src.getUnitCost());
            l.setValue(Costing.fromGr(part));
            out.add(l);
        }
        return out;
    }

    /** Draft PZK: lines preview + pending per-unit delta on the PZ batches (SCR-304 cost KPI). */
    private List<StockDocumentLine> correctionDraft(UUID company, StockDocument doc, StockDocInput in) {
        Optional<CorrectionPlan> plan;
        try {
            plan = correctionPlan(company, in);
        } catch (NumberFormatException e) {
            plan = Optional.empty();
        }
        if (plan.isEmpty()) {
            doc.setValue(BigDecimal.ZERO);
            return inputLines(doc, in, false);
        }
        CorrectionPlan p = plan.get();
        Locked locked = ledger.lockOffers(offerIds(p.pzLines()));
        for (int i = 0; i < p.pzLines().size(); i++) {
            StockDocumentLine pzLine = p.pzLines().get(i);
            if (pzLine.getBatchId() == null || pzLine.getQuantity() <= 0) {
                continue;
            }
            long part = p.parts()[i];
            locked.byId(pzLine.getBatchId()).ifPresent(b ->
                    b.setPendingCostDelta(part == 0 ? null : perUnit(part, pzLine.getQuantity())));
        }
        doc.setValue(Costing.fromGr(p.amountGr()));
        return correctionLines(doc, p);
    }

    private void clearPendingDeltas(UUID company, String pzNumber) {
        if (pzNumber == null) {
            return;
        }
        docs.findByOwnerCompanyIdAndNumber(company, pzNumber).ifPresent(pz -> {
            List<StockDocumentLine> pzLines = lines.findByDocumentIdOrderByLineNo(pz.getId());
            Locked locked = ledger.lockOffers(offerIds(pzLines));
            pzLines.stream().map(StockDocumentLine::getBatchId).filter(Objects::nonNull)
                    .forEach(id -> locked.byId(id).ifPresent(b -> b.setPendingCostDelta(null)));
        });
    }

    /** A numbered draft (wizard PZ, pre-numbered PZK) keeps its number when it stays in the same warehouse. */
    private String number(StockDocument doc, Warehouse wh) {
        String prefix = doc.getType() + "/" + wh.getCode() + "/";
        if (doc.getNumber() != null && doc.getNumber().startsWith(prefix)) {
            return doc.getNumber();
        }
        planUsage.countUserDocument(wh.getOwnerCompanyId());
        return sequences.next(wh.getId(), wh.getCode(), doc.getType());
    }

    private static BigDecimal perUnit(long partGr, int quantity) {
        return BigDecimal.valueOf(partGr).divide(BigDecimal.valueOf(quantity).movePointRight(2), 4, RoundingMode.HALF_UP);
    }

    // =================================================================== related documents (SCR-310)

    private List<RelatedDocument> related(UUID company, StockDocument doc, List<StockDocumentLine> docLines) {
        Map<UUID, RelatedDocument> out = new LinkedHashMap<>();
        if (doc.getNumber() != null) {
            docs.findByOwnerCompanyIdAndRefDocNo(company, doc.getNumber())
                    .forEach(d -> add(out, doc, d, "correction", null, null));
        }
        if (doc.getRefDocNo() != null) {
            docs.findByOwnerCompanyIdAndNumber(company, doc.getRefDocNo())
                    .ifPresent(d -> add(out, doc, d, "corrected", null, null));
        }
        List<UUID> batchIds = docLines.stream().map(StockDocumentLine::getBatchId).filter(Objects::nonNull)
                .distinct().toList();
        if (batchIds.isEmpty()) {
            return List.copyOf(out.values());
        }
        Map<UUID, Batch> lineBatches = batches.findAllById(batchIds).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        if ("PZ".equals(doc.getType()) || "PW".equals(doc.getType())) {
            List<BatchMovement> outgoing = new ArrayList<>(movements.findByBatchIdInOrderByAtAsc(batchIds).stream()
                    .filter(m -> m.getQuantity() < 0 && !m.getDocumentNo().equals(doc.getNumber())).toList());
            java.util.Collections.reverse(outgoing);
            Map<String, StockDocument> byNumber = byNumber(company,
                    outgoing.stream().map(BatchMovement::getDocumentNo).collect(Collectors.toSet()));
            for (BatchMovement m : outgoing) {
                String kind = switch (m.getDocumentType()) {
                    case "MM" -> "transfer";
                    case "RW" -> "writeOff";
                    default -> "issue";
                };
                Batch b = lineBatches.get(m.getBatchId());
                add(out, doc, byNumber.get(m.getDocumentNo()), kind, b == null ? null : b.getBatchNo(), -m.getQuantity());
            }
        } else if (!"PZK".equals(doc.getType())) {
            Map<String, StockDocument> byNumber = byNumber(company,
                    lineBatches.values().stream().map(Batch::getReceiptNo).collect(Collectors.toSet()));
            for (UUID id : batchIds) {
                Batch b = lineBatches.get(id);
                if (b != null) {
                    add(out, doc, byNumber.get(b.getReceiptNo()), "receipt", b.getBatchNo(), null);
                }
            }
        }
        return List.copyOf(out.values());
    }

    private Map<String, StockDocument> byNumber(UUID company, Collection<String> numbers) {
        if (numbers.isEmpty()) {
            return Map.of();
        }
        return docs.findByOwnerCompanyIdAndNumberIn(company, numbers).stream()
                .collect(Collectors.toMap(StockDocument::getNumber, Function.identity(), (a, b) -> a));
    }

    private static void add(Map<UUID, RelatedDocument> out, StockDocument self, StockDocument other, String kind,
                            String batchNo, Integer quantity) {
        if (other == null || other.getId().equals(self.getId()) || out.containsKey(other.getId())
                || other.getNumber() == null) {
            return;
        }
        out.put(other.getId(), new RelatedDocument(other.getId().toString(), other.getNumber(), other.getType(),
                other.getStatus(), kind, batchNo, quantity));
    }

    // =================================================================== mapping

    StockDocumentView view(StockDocument d, List<StockDocumentLine> docLines, Map<UUID, Warehouse> wh) {
        Map<String, String> labels = docLines.stream().anyMatch(l -> l.getEnteredUnit() != null)
                ? refs.unitLabels() : Map.of();
        Map<UUID, String> keys = docLines.stream().anyMatch(l -> l.getLinkedLineId() != null)
                ? docLines.stream().collect(java.util.stream.Collectors.toMap(StockDocumentLine::getId,
                        StockDocumentLine::getLineKey))
                : Map.of();
        Warehouse w = wh.get(d.getWarehouseId());
        Warehouse t = d.getTargetWarehouseId() == null ? null : wh.get(d.getTargetWarehouseId());
        return new StockDocumentView(
                d.getId().toString(),
                d.getNumber(),
                d.getType(),
                d.getStatus(),
                w == null ? "" : w.getCode(),
                t == null ? null : t.getCode(),
                d.getSupplierName(),
                d.getSupplierDocNo(),
                d.getDocDate() == null ? null : d.getDocDate().toString(),
                d.getReason(),
                d.getTransport(),
                d.getNote(),
                JsonText.read(d.getCostsJson(), COSTS, List.of()),
                d.getRefDocNo(),
                d.getCorrectionJson() == null ? null : JsonText.read(d.getCorrectionJson(), CORRECTION, null),
                d.getCounterparty(),
                d.getOrderNo(),
                docLines.stream().map(l -> lineView(l, labels, keys)).toList(),
                Dec.money(d.getValue()),
                d.getCreatedBy(),
                d.getPostedAt() == null ? null : d.getPostedAt().toString(),
                d.getPostedBy(),
                d.getAutoTripNo() == null ? null : new AutoCreated(d.getAutoTripNo()),
                d.getCounterpartyId() == null ? null : d.getCounterpartyId().toString(),
                d.getSalesOrderId() == null ? null : d.getSalesOrderId().toString(),
                d.getPurchaseOrderId() == null ? null : d.getPurchaseOrderId().toString(),
                d.getTradeOrderNo());
    }

    private static StockDocLineView lineView(StockDocumentLine l, Map<String, String> labels, Map<UUID, String> keys) {
        return new StockDocLineView(l.getLineKey(), l.getOfferId() == null ? null : l.getOfferId().toString(),
                l.getProductName(), l.getShortName(), blankToNull(l.getGtin()),
                l.getUnit(), l.getBatchNo(), l.getExpiresAt() == null ? null : l.getExpiresAt().toString(),
                l.getQuantity(), Dec.money(l.getPrice()), l.getWeightKgPerUnit().doubleValue(),
                Dec.money(l.getAllocated()), Dec.money(l.getUnitCost()), Dec.money(l.getValue()),
                l.getEnteredQuantity(), l.getEnteredUnit(),
                l.getEnteredUnit() == null ? null : labels.getOrDefault(l.getEnteredUnit(), l.getEnteredUnit()),
                l.getEnteredPrice() == null ? null : Dec.money(l.getEnteredPrice()),
                l.getReason(), l.getLinkedLineId() == null ? null : keys.get(l.getLinkedLineId()),
                l.getOrderLineId() == null ? null : l.getOrderLineId().toString());
    }

    private static Instant sortKey(StockDocument d) {
        if (d.getPostedAt() != null) {
            return d.getPostedAt();
        }
        LocalDate date = d.getDocDate() == null ? LocalDate.EPOCH : d.getDocDate();
        return date.atStartOfDay(NexlifyTime.ZONE).toInstant();
    }

    // =================================================================== input handling

    private StockDocument newDocument(UUID company) {
        StockDocument doc = new StockDocument();
        doc.setId(UUID.randomUUID());
        doc.setOwnerCompanyId(company);
        doc.setStatus(StockDocument.DRAFT);
        doc.setCreatedAt(clock.instant());
        doc.setCreatedBy(Caller.actor());
        return doc;
    }

    private StockDocument find(UUID company, String idOrNumber) {
        UUID id = Ids.uuidOrNull(idOrNumber);
        Optional<StockDocument> doc = id != null ? docs.findByIdAndOwnerCompanyId(id, company)
                : docs.findByOwnerCompanyIdAndNumber(company, idOrNumber);
        return doc.orElseThrow(() -> new NotFoundException("Stock document not found"));
    }

    /** Row-locks the document (resolving a number to the id without loading the entity first). */
    private StockDocument lock(UUID company, String idOrNumber) {
        UUID id = Ids.uuidOrNull(idOrNumber);
        if (id == null) {
            id = docs.idByNumber(company, idOrNumber)
                    .orElseThrow(() -> new NotFoundException("Stock document not found"));
        }
        StockDocument doc = docs.lockById(id).filter(d -> company.equals(d.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("Stock document not found"));
        return doc;
    }

    private StockDocument lockDraft(UUID company, String idOrNumber) {
        StockDocument doc = lock(company, idOrNumber);
        if (!doc.isDraft()) {
            throw new ConflictException("DOCUMENT_ALREADY_POSTED", "Document is " + doc.getStatus());
        }
        return doc;
    }

    private void fill(StockDocument doc, StockDocInput in, String type, Warehouse wh, UUID company, boolean strict) {
        if (doc.getNumber() != null && !type.equals(doc.getType()) && doc.getType() != null) {
            throw invalid("The type of a numbered draft cannot change", Map.of("reason", "type"));
        }
        if (doc.getType() != null && !type.equals(doc.getType()) && !CostVisibility.canSeeCost()) {
            // prices and costs of a stored draft are invisible to this caller: a type change would rewrite them
            throw invalid("The type of an existing draft cannot be changed by a role that cannot see costs",
                    Map.of("reason", "type"));
        }
        String counterpartyName = chooseCounterparty(doc, in, type, company);
        if ("PZ".equals(type) && counterpartyName != null && !doc.isTradeLinked()) {
            in = withSupplier(in, counterpartyName);
        }
        doc.setType(type);
        doc.setWarehouseId(wh.getId());
        doc.setDocDate(strict ? date(in.date()) : dateOrToday(in.date()));
        doc.setTargetWarehouseId(null);
        if ("MM".equals(type)) {
            refs.ownWarehouse(company, in.targetWarehouseCode()).ifPresent(t -> doc.setTargetWarehouseId(t.getId()));
        }
        doc.setSupplierName("PZ".equals(type) ? blankToNull(in.supplierName()) : null);
        doc.setSupplierDocNo("PZ".equals(type) ? blankToNull(in.supplierDocNo()) : null);
        doc.setReason(blankToNull(in.reason()));
        doc.setTransport("MM".equals(type) ? blankToNull(in.transport()) : null);
        doc.setNote(blankToNull(in.note()));
        doc.setRefDocNo("PZK".equals(type) ? blankToNull(in.refDocNo()) : null);
        doc.setCorrectionJson("PZK".equals(type) && in.correction() != null ? JsonText.write(in.correction()) : null);
        // a role that cannot see cost is sent a document without them and cannot change them: keep what is stored
        boolean keepCosts = !CostVisibility.canSeeCost()
                && in.id() != null && !in.id().isBlank() && doc.getCostsJson() != null;
        if (!keepCosts) {
            doc.setCostsJson(JsonText.write("PZ".equals(type) ? costs(in.costs(), strict) : List.of()));
        }
        doc.setCounterparty(("WZ".equals(type) || doc.isTradeLinked()) && counterpartyName != null
                ? counterpartyName.substring(0, Math.min(512, counterpartyName.length())) : counterparty(in, type));
    }

    /**
     * Returns the name of the counterparty chosen by the client, which counts only on a plain PZ / WZ (a document
     * with an order link keeps its own counterparty id through every save and takes its text from the name). It must be an ACTIVE counterparty of the company (unknown, foreign or malformed id: 404
     * {@code COUNTERPARTY_NOT_FOUND}; archived: 409 {@code COUNTERPARTY_ARCHIVED}); the printed counterparty text
     * (and the supplier of a PZ) then follow its name. Any other document type stores no counterparty id.
     */
    // The customer/supplier kind is deliberately not checked here: a returned delivery to a supplier is a WZ to a supplier.
    private String chooseCounterparty(StockDocument doc, StockDocInput in, String type, UUID company) {
        if (doc.isTradeLinked()) {
            // the counterparty id of an order document is fixed; its printed text follows the counterparty's name
            return doc.getCounterpartyId() == null ? null
                    : refs.counterpartyName(company, doc.getCounterpartyId()).orElse(null);
        }
        boolean plain = "PZ".equals(type) || "WZ".equals(type);
        String raw = in.counterpartyId();
        if (!plain || raw == null || raw.isBlank()) {
            doc.setCounterpartyId(null);
            return null;
        }
        UUID id = Ids.uuidOrNull(raw.trim());
        StockRefs.CounterpartyRef ref = id == null ? null : refs.counterpartyRef(company, id).orElse(null);
        if (ref == null) {
            throw new NotFoundException("COUNTERPARTY_NOT_FOUND", "Counterparty not found");
        }
        if (ref.archived()) {
            throw new ConflictException("COUNTERPARTY_ARCHIVED", "Counterparty is archived: " + ref.name());
        }
        doc.setCounterpartyId(id);
        return ref.name();
    }

    private static StockDocInput withSupplier(StockDocInput in, String supplier) {
        return new StockDocInput(in.id(), in.type(), in.warehouseCode(), in.targetWarehouseCode(), supplier,
                in.supplierDocNo(), in.date(), in.reason(), in.transport(), in.note(), in.lines(), in.costs(),
                in.refDocNo(), in.correction(), in.counterpartyId());
    }

    private static String counterparty(StockDocInput in, String type) {
        String text = switch (type) {
            case "PZ" -> java.util.stream.Stream.of(in.supplierName(), in.supplierDocNo())
                    .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(" · "));
            case "MM" -> in.warehouseCode() + " → "
                    + (in.targetWarehouseCode() == null ? "?" : in.targetWarehouseCode()) + " (przesunięcie)";
            case "PZK" -> "korekta do " + Objects.requireNonNullElse(in.refDocNo(), "");
            default -> blankToNull(in.note()) != null ? in.note().trim()
                    : in.reason() == null ? "" : reasonText(in.reason());
        };
        return text.length() > 512 ? text.substring(0, 512) : text;
    }

    private static List<StockDocCost> costs(List<StockDocCost> costs, boolean strict) {
        if (costs == null) {
            return List.of();
        }
        List<StockDocCost> out = new ArrayList<>();
        for (int i = 0; i < costs.size(); i++) {
            StockDocCost c = costs.get(i);
            BigDecimal amount;
            try {
                amount = Dec.parseOrNull(c.amount());
            } catch (NumberFormatException e) {
                amount = null;
            }
            String kind = c.kind() == null ? "OTHER" : c.kind();
            String key = Costing.KEY_VALUE.equals(c.key()) ? Costing.KEY_VALUE : Costing.KEY_WEIGHT;
            if (strict && (amount == null || amount.signum() < 0 || !COST_KINDS.contains(kind))) {
                throw invalid("Invalid additional cost", Map.of("reason", "cost", "cost", i + 1));
            }
            out.add(new StockDocCost(c.id() == null || c.id().isBlank() ? "c" + (i + 1) : c.id(), kind,
                    blankToNull(c.note()), Dec.money(amount == null ? BigDecimal.ZERO : amount), key));
        }
        return out;
    }

    private List<CostIn> costIns(StockDocument doc) {
        return JsonText.read(doc.getCostsJson(), COSTS, List.<StockDocCost>of()).stream()
                .map(c -> new CostIn(Costing.toGr(Dec.parseOrNull(c.amount())), c.key())).toList();
    }

    /** Lines as entered (priced with the document's costs for PZ). */
    private List<StockDocumentLine> inputLines(StockDocument doc, StockDocInput in, boolean strict) {
        List<StockDocLineInput> input = in.lines() == null ? List.of() : in.lines();
        List<StockDocumentLine> out = new ArrayList<>();
        // a cost-blind role never sees the price of a stored line, so it cannot send it back (C1)
        boolean blind = !CostVisibility.canSeeCost();
        boolean linked = doc.isTradeLinked();
        List<StockDocumentLine> stored = (blind || linked) && in.id() != null && !in.id().isBlank()
                ? lines.findByDocumentIdOrderByLineNo(doc.getId()) : List.of();
        for (int i = 0; i < input.size(); i++) {
            StockDocLineInput li = input.get(i);
            StockDocumentLine l = new StockDocumentLine();
            l.setId(UUID.randomUUID());
            l.setDocumentId(doc.getId());
            l.setLineNo(i + 1);
            l.setLineKey(li.id() == null || li.id().isBlank() ? "l" + (i + 1) : li.id());
            l.setRequestedProductId(blankToNull(li.productId()));
            if (linked) {
                // an explicit id wins; a line re-sent without it (editors do not know the field) keeps its stored
                // link, matched by line key only; a plain document never carries an order line
                UUID orderLine = Ids.uuidOrNull(li.orderLineId());
                if (orderLine == null && blankToNull(li.id()) != null) {
                    StockDocumentLine match = findStored(stored, li);
                    orderLine = match == null ? null : match.getOrderLineId();
                }
                l.setOrderLineId(orderLine);
            }
            l.setProductName(Objects.requireNonNullElse(li.productName(), ""));
            l.setShortName(li.shortName() == null || li.shortName().isBlank() ? l.getProductName() : li.shortName());
            l.setGtin(blankToNull(li.gtin()));
            l.setUnit(li.unit() == null || li.unit().isBlank() ? "szt." : li.unit());
            l.setRequestedUnit(blankToNull(li.unit()));
            l.setBatchNo(li.batchNo() == null ? "" : li.batchNo().trim());
            int row = i + 1;
            String place = blankToNull(li.location() == null ? null : li.location().trim());
            if (place != null && place.length() > MAX_LOCATION) {
                throw rowInvalid(row, "location", "Location is longer than " + MAX_LOCATION + " characters").get();
            }
            l.setLocationCode(place);
            try {
                l.setExpiresAt(li.expiresAt() == null || li.expiresAt().isBlank() ? null
                        : LocalDate.parse(li.expiresAt().substring(0, Math.min(10, li.expiresAt().length()))));
                BigDecimal price = Dec.parseOrNull(li.price());
                if (blind) {
                    // R2: a cost-blind caller never overwrites what it cannot see, and never books free goods silently
                    StockDocumentLine match = findStored(stored, li);
                    if (match != null) {
                        price = carriedPrice(match, li);
                        if (price != null) {
                            l.setEnteredPrice(match.getEnteredPrice());
                        }
                    }
                    if (price == null && ("PZ".equals(doc.getType()) || "PW".equals(doc.getType()))) {
                        throw rowInvalid(row, "price", "Price required for line " + row + ": "
                                + (match == null ? "it has no price" : "the stored price cannot be converted")).get();
                    }
                }
                l.setPrice(price == null ? BigDecimal.ZERO : price);
            } catch (DateTimeParseException | NumberFormatException e) {
                throw rowInvalid(row, "default", "Invalid line data").get();
            }
            l.setQuantity(li.quantity() == null ? 0 : li.quantity());
            l.setWeightKgPerUnit(li.weightKgPerUnit() == null ? BigDecimal.ZERO
                    : BigDecimal.valueOf(li.weightKgPerUnit()));
            if (strict && (l.getQuantity() <= 0 || l.getBatchNo().isEmpty())) {
                throw rowInvalid(row, "required", "Quantity and batch number are required").get();
            }
            out.add(l);
        }
        List<CostIn> costs = "PZ".equals(doc.getType()) ? costIns(doc) : List.of();
        applyPricing(out, Costing.priceLines(lineIns(out), costs));
        doc.setValue(Costing.fromGr(Costing.totalGr(lineIns(out), costs)));
        return out;
    }

    /**
     * The stored draft line an input line stands for (its price is carried for a cost-blind caller):
     * <ol>
     *   <li>a line WITH an id: the stored line of that key (of a compatible product), unless the input names an
     *       {@code orderLineId} other than the stored line's - a price never moves to another order line;</li>
     *   <li>otherwise, on a trade-linked document: the FIRST stored line (lowest {@code line_no}) with the same
     *       {@code orderLineId} (a line split into two batches); the trade listener ties an order line to one product;</li>
     *   <li>a line WITHOUT an id: the stored line of the same product and batch.</li>
     * </ol>
     * Known limit: the product compared is the typed {@code productId}; a line resolved only later (by GTIN) is checked
     * by the trade listener on linked documents, not here.
     */
    private static StockDocumentLine findStored(List<StockDocumentLine> stored, StockDocLineInput li) {
        if (stored.isEmpty()) {
            return null;
        }
        String key = blankToNull(li.id());
        UUID product = Ids.uuidOrNull(blankToNull(li.productId()));
        String batch = li.batchNo() == null ? "" : li.batchNo().trim();
        java.util.function.Predicate<StockDocumentLine> sameProduct =
                s -> product == null || s.getOfferId() == null || product.equals(s.getOfferId());
        if (key != null) {
            String named = blankToNull(li.orderLineId());
            UUID orderLine = Ids.uuidOrNull(named);
            StockDocumentLine byKey = stored.stream().filter(s -> key.equals(s.getLineKey())).filter(sameProduct)
                    .filter(s -> named == null || (orderLine != null && orderLine.equals(s.getOrderLineId())))
                    .findFirst().orElse(null);
            if (byKey != null) {
                return byKey;
            }
            // a new line (never another stored line by key) that names an order line carries the price of the
            // first stored line of that order line
            return orderLine == null ? null : stored.stream().filter(s -> orderLine.equals(s.getOrderLineId()))
                    .filter(sameProduct).findFirst().orElse(null);
        }
        return product == null ? null : stored.stream()
                .filter(s -> product.equals(s.getOfferId()) && batch.equals(s.getBatchNo())).findFirst().orElse(null);
    }

    /**
     * The stored price of a matched line, per the unit now typed on the line: unchanged when the unit is the same,
     * converted through the product's unit factors when it changed (the price per base unit stays the same), null when
     * that is impossible (unknown product, unit not configured).
     */
    private BigDecimal carriedPrice(StockDocumentLine match, StockDocLineInput li) {
        String unit = li.unit() == null || li.unit().isBlank() ? "szt." : li.unit();
        if (unit.equals(match.getUnit())) {
            return match.getPrice();
        }
        UUID product = match.getOfferId() != null ? match.getOfferId() : Ids.uuidOrNull(blankToNull(li.productId()));
        ProductInfo info = product == null ? null : refs.products(Set.of(product)).get(product);
        if (info == null) {
            return null;
        }
        try {
            int from = units.toBase(product, info.baseUnit(), info.baseUnitLabel(), match.getUnit(), 1,
                    BigDecimal.ONE).baseQuantity();
            int to = units.toBase(product, info.baseUnit(), info.baseUnitLabel(), unit, 1, BigDecimal.ONE)
                    .baseQuantity();
            return match.getPrice().multiply(BigDecimal.valueOf(to)).divide(BigDecimal.valueOf(from), 4,
                    RoundingMode.HALF_UP);
        } catch (ValidationException unknownUnit) {
            return null;
        }
    }

    private void resolveOffersLeniently(UUID company, List<StockDocumentLine> docLines) {
        if (docLines.isEmpty()) {
            return;
        }
        List<ProductInfo> candidates = refs.companyProducts(company);
        for (StockDocumentLine l : docLines) {
            UUID typed = requestedProduct(l);
            if (typed != null) {
                // a line that names its product by id only (a draft made from an order) shows the product's name
                candidates.stream().filter(p -> p.productId().equals(typed)).findFirst()
                        .ifPresent(p -> applyProduct(l, p));
                continue;
            }
            try {
                StockRefs.match(candidates, l.getGtin(), l.getProductName(), l.getShortName())
                        .ifPresent(p -> l.setOfferId(p.productId()));
            } catch (ConflictException ambiguous) {
                // a draft keeps the line unresolved; posting reports the ambiguity
            }
        }
    }

    /** The product id the caller typed on the line; {@code null} when none, a malformed one never matches. */
    private static UUID requestedProduct(StockDocumentLine l) {
        String raw = l.getRequestedProductId();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return new UUID(0, 0);
        }
    }

    /**
     * Posting is strict: an explicit {@code productId} must be an ACTIVE product of the company, otherwise the line is
     * matched by GTIN, SKU and name; no product at all is {@code PRODUCT_NOT_FOUND} (nothing is created).
     */
    private static ProductInfo resolveProduct(List<ProductInfo> candidates, Map<String, Map<UUID, String>> unitGtins,
                                              StockDocumentLine l) {
        UUID typed = requestedProduct(l);
        if (typed != null) {
            return candidates.stream().filter(p -> p.productId().equals(typed)).findFirst()
                    .orElseThrow(StockDocumentService::productNotFound);
        }
        return StockRefs.match(candidates, unitGtins, l.getGtin(), l.getProductName(), l.getShortName())
                .orElseThrow(StockDocumentService::productNotFound);
    }

    /**
     * Turns the quantity and price typed in an additional unit of the product into base units (ruling 8). A blank unit
     * on a line found by the GTIN of an additional unit defaults to that unit.
     */
    private void convertToBase(StockDocumentLine l, ProductInfo p, Map<String, Map<UUID, String>> unitGtins,
                               boolean priced) {
        if (p == null) {
            return;
        }
        String typed = l.getRequestedUnit();
        if (typed == null && l.getGtin() != null && !l.getGtin().trim().equals(p.gtin())) {
            typed = unitGtins.getOrDefault(l.getGtin().trim(), Map.of()).get(p.productId());
        }
        BigDecimal typedPrice = l.getPrice();
        UnitService.Converted c = units.toBase(p.productId(), p.baseUnit(), p.baseUnitLabel(), typed, l.getQuantity(),
                l.getPrice());
        l.setQuantity(c.baseQuantity());
        l.setPrice(c.basePrice());
        l.setEnteredQuantity(c.enteredQuantity());
        l.setEnteredUnit(c.enteredUnit());
        // received lines are valued at entered quantity x entered price; issued lines are valued at batch cost
        l.setEnteredPrice(c.enteredUnit() != null && priced ? typedPrice : null);
        if (c.enteredUnit() != null) {
            l.setUnit(p.baseUnitLabel());
            if (c.enteredQuantity() != null && c.enteredQuantity() > 0 && l.getWeightKgPerUnit() != null) {
                // the weight was typed per entered unit (a carton); landed cost is allocated per base unit
                int factor = c.baseQuantity() / c.enteredQuantity();
                if (factor > 1) {
                    l.setWeightKgPerUnit(l.getWeightKgPerUnit().divide(BigDecimal.valueOf(factor), 4,
                            RoundingMode.HALF_UP));
                }
            }
        }
    }

    private static NotFoundException productNotFound() {
        return new NotFoundException("PRODUCT_NOT_FOUND", "Product not found");
    }

    private static void applyProduct(StockDocumentLine l, ProductInfo p) {
        if (p == null) {
            return;
        }
        l.setOfferId(p.productId());
        if (l.getProductName() == null || l.getProductName().isBlank()) {
            l.setProductName(p.name());
        }
        if (l.getShortName() == null || l.getShortName().isBlank()) {
            l.setShortName(l.getProductName());
        }
        if (l.getGtin() == null) {
            l.setGtin(p.gtin());
        }
        if (l.getUnit() == null || l.getUnit().isBlank()) {
            l.setUnit(p.baseUnitLabel());
        }
    }

    private static void applyPricing(List<StockDocumentLine> docLines, List<LineOut> priced) {
        for (int i = 0; i < docLines.size(); i++) {
            StockDocumentLine l = docLines.get(i);
            LineOut p = priced.get(i);
            l.setAllocated(Costing.fromGr(p.allocatedGr()));
            l.setUnitCost(Costing.fromGr(p.unitCostGr()));
            l.setValue(Costing.fromGr(p.valueGr()));
        }
    }

    private static List<LineIn> lineIns(List<StockDocumentLine> docLines) {
        return docLines.stream().map(l -> new LineIn(l.getQuantity(), l.getPrice(), l.getWeightKgPerUnit(),
                l.getEnteredQuantity() == null || l.getEnteredPrice() == null ? null
                        : (long) l.getEnteredQuantity() * Costing.toGr(l.getEnteredPrice()))).toList();
    }

    private void replaceLines(StockDocument doc, List<StockDocumentLine> docLines) {
        lines.deleteByDocument(doc.getId());
        docLines.forEach(l -> l.setDocumentId(doc.getId()));
        lines.saveAll(docLines);
    }

    private static Set<UUID> offerIds(List<StockDocumentLine> docLines) {
        return docLines.stream().map(StockDocumentLine::getOfferId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void requireLines(List<StockDocumentLine> docLines) {
        if (docLines.isEmpty()) {
            throw invalid("No lines", Map.of("reason", "empty"));
        }
    }

    private String type(StockDocInput in) {
        String type = in.type() == null ? "" : in.type().trim().toUpperCase(java.util.Locale.ROOT);
        if (!FORM_TYPES.contains(type)) {
            throw invalid("Unsupported document type: " + in.type(), Map.of("reason", "type"));
        }
        return type;
    }

    private Warehouse warehouse(UUID company, String code) {
        return refs.ownWarehouse(company, code)
                .orElseThrow(() -> invalid("Unknown warehouse " + code, Map.of("reason", "warehouse")));
    }

    private static void requireRole(String type) {
        List<String> roles = APPROVE_TYPES.contains(type) ? APPROVE_ROLES : WRITE_ROLES;
        if (roles.stream().noneMatch(Caller::hasRole)) {
            throw new ForbiddenException("STOCK_DOCUMENT_FORBIDDEN", type + " requires one of " + roles);
        }
    }

    private void checkPeriod(String type, LocalDate date) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        YearMonth month = YearMonth.from(date);
        YearMonth current = YearMonth.from(today);
        if (month.isBefore(current)) {
            boolean pzkGrace = "PZK".equals(type) && month.equals(current.minusMonths(1)) && today.getDayOfMonth() <= 5;
            if (!pzkGrace) {
                throw new ValidationException("COSTING_PERIOD_CLOSED", "Costing period " + month + " is closed",
                        List.of(new FieldViolation("period", "COSTING_PERIOD_CLOSED", month.toString())));
            }
        }
    }

    private static LocalDate date(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("Document date is required", Map.of("reason", "date"));
        }
        try {
            return LocalDate.parse(raw.substring(0, Math.min(10, raw.length())));
        } catch (DateTimeParseException e) {
            throw invalid("Invalid document date", Map.of("reason", "date"));
        }
    }

    private LocalDate dateOrToday(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        }
        return date(raw);
    }

    static String reasonText(String reason) {
        return REASON_TEXT.getOrDefault(reason, reason);
    }

    private static String stripPlus(String value) {
        return value == null ? null : value.trim().replaceFirst("^\\+", "");
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    // =================================================================== errors (frontend codes, 85 §5)

    private static final int MAX_LOCATION = 64;

    static ValidationException invalid(String detail, Map<String, ?> fields) {
        List<FieldViolation> errors = new ArrayList<>();
        fields.forEach((k, v) -> errors.add(new FieldViolation(k, "DOCUMENT_INVALID", String.valueOf(v))));
        return new ValidationException("DOCUMENT_INVALID", detail, errors);
    }

    static java.util.function.Supplier<ValidationException> rowInvalid(int row, String reason, String detail) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("row", row);
        fields.put("reason", reason);
        return () -> invalid(detail, fields);
    }

    static DomainException batchConsumed(int row, String batchNo) {
        List<FieldViolation> errors = new ArrayList<>();
        if (row > 0) {
            errors.add(new FieldViolation("row", "BATCH_ALREADY_CONSUMED", String.valueOf(row)));
        }
        errors.add(new FieldViolation("batch", "BATCH_ALREADY_CONSUMED", batchNo));
        return new DomainException("BATCH_ALREADY_CONSUMED", HttpStatus.CONFLICT,
                "Batch " + batchNo + " has already been consumed", errors);
    }

    private List<TradeDocumentPort> tradePorts = List.of();

    /** Setter injection keeps the constructor stable; empty until {@code trade} provides its port. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTradePorts(List<TradeDocumentPort> ports) {
        this.tradePorts = ports == null ? List.of() : List.copyOf(ports);
    }

    /** Calls the trade ports for a document linked to a sales or purchase order; inside the caller's transaction. */
    private void tradePorts(StockDocument doc, java.util.function.Consumer<TradeDocumentPort> call) {
        if (doc.isTradeLinked()) {
            tradePorts.forEach(call);
        }
    }

    private com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage;

    @org.springframework.beans.factory.annotation.Autowired
    void setPlanUsage(com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage) {
        this.planUsage = planUsage;
    }
}
