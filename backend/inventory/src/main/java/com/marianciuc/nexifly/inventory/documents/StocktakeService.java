package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Clock;
import java.util.ArrayList;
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
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.PostedTotals;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StartStocktakeInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StocktakeLineView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StocktakeView;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Booking;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Locked;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.location.LocationService;
import com.marianciuc.nexifly.inventory.location.WarehouseZone;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.ReservationLine;
import com.marianciuc.nexifly.inventory.stock.ReservationLineRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;

/**
 * Stocktakes (INW, vault 34 §7.3, frontend {@code warehouse/stocktakes.ts}): sheet of the batches in scope with a
 * system-quantity snapshot, counts, recounts above the tolerance {@code max(1; 0.5 %)}, moving reservations off a short
 * batch, and posting (INW document + batch corrections).
 */
@Service
public class StocktakeService {

    static final String OPEN = "OPEN";
    static final String COUNTING = "COUNTING";
    static final String COUNTED = "COUNTED";
    static final String POSTED = "POSTED";

    private final StocktakeRepository stocktakes;
    private final StocktakeLineRepository stocktakeLines;
    private final StockDocumentRepository docs;
    private final StockDocumentLineRepository docLines;
    private final BatchRepository batches;
    private final ReservationLineRepository reservationLines;
    private final StockQueries queries;
    private final StockLedger ledger;
    private final StockRefs refs;
    private final DocumentSequences sequences;
    private final StockEvents events;
    private final EntityManager em;
    private final Clock clock;
    private final LowStockMonitor lowStock;

    public StocktakeService(StocktakeRepository stocktakes, StocktakeLineRepository stocktakeLines,
                            StockDocumentRepository docs, StockDocumentLineRepository docLines,
                            BatchRepository batches, ReservationLineRepository reservationLines, StockQueries queries,
                            StockLedger ledger, StockRefs refs, DocumentSequences sequences, StockEvents events,
                            LowStockMonitor lowStock, EntityManager em, Clock clock) {
        this.stocktakes = stocktakes;
        this.stocktakeLines = stocktakeLines;
        this.docs = docs;
        this.docLines = docLines;
        this.batches = batches;
        this.reservationLines = reservationLines;
        this.queries = queries;
        this.ledger = ledger;
        this.refs = refs;
        this.sequences = sequences;
        this.events = events;
        this.em = em;
        this.lowStock = lowStock;
        this.clock = clock;
    }

    // Setter injection keeps the constructor above unchanged (the ArchUnit freeze store records it).
    private LocationService locations;

    @org.springframework.beans.factory.annotation.Autowired
    void setLocations(LocationService locations) {
        this.locations = locations;
    }

    // =================================================================== line state (mirrors stocktakeLineState)

    static double tolerance(int expected) {
        return Math.max(1, expected * 0.005);
    }

    static String state(StocktakeLine line, boolean reserved) {
        if (line.getCounted() == null) {
            return "PENDING";
        }
        int diff = line.diff();
        if (diff == 0) {
            return "MATCH";
        }
        if (Math.abs(diff) <= tolerance(line.getExpected())) {
            return "TOLERANCE";
        }
        if (diff < 0 && reserved) {
            return "RESERVED";
        }
        return line.isRecounted() ? "CONFIRMED" : "RECOUNT";
    }

    // =================================================================== reads

    @Transactional(readOnly = true)
    public List<StocktakeView> list() {
        UUID company = Caller.companyId();
        List<Stocktake> all = stocktakes.findByOwnerCompanyIdOrderByStartedAtDesc(company);
        Map<UUID, List<StocktakeLine>> byId = all.isEmpty() ? Map.of()
                : stocktakeLines.findByStocktakeIdInOrderByLineNo(all.stream().map(Stocktake::getId).toList()).stream()
                .collect(Collectors.groupingBy(StocktakeLine::getStocktakeId));
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        Map<UUID, String> reserved = reservedOrders(byId.values().stream().flatMap(List::stream)
                .filter(l -> l.getCounted() == null || l.diff() < 0).toList());
        return all.stream().map(s -> view(s, byId.getOrDefault(s.getId(), List.of()), wh, reserved)).toList();
    }

    @Transactional(readOnly = true)
    public StocktakeView get(String idOrNumber) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuidOrNull(idOrNumber);
        Stocktake s = (id != null ? stocktakes.findById(id) : stocktakes.findByOwnerCompanyIdAndNumber(company, idOrNumber))
                .filter(x -> company.equals(x.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("Stocktake not found"));
        return view(s);
    }

    // =================================================================== commands

    /** DLG-308: opens the sheet (COUNTING) with the batches stored in the scope. */
    @Transactional
    public StocktakeView start(StartStocktakeInput in) {
        UUID company = Caller.companyId();
        Warehouse wh = refs.ownWarehouse(company, in == null ? null : in.warehouseCode())
                .orElseThrow(() -> new ValidationException("STOCKTAKE_INVALID", "Unknown warehouse",
                        List.of(new FieldViolation("warehouseCode", "STOCKTAKE_INVALID", "unknown"))));
        String zoneId = in.zoneId() == null || in.zoneId().isBlank() ? null : in.zoneId().trim();
        Set<UUID> zoneLocations = null;
        if (zoneId != null) {
            // A zone UUID, or the legacy "{WH}-{zone code}" form; either must be a zone of this warehouse.
            Optional<WarehouseZone> zone = locations.zoneOfScope(wh.getId(), wh.getCode(), zoneId);
            if (zone.isPresent()) {
                zoneLocations = locations.locationIdsOf(zone.get().getId());
            } else if (zoneId.startsWith(wh.getCode() + "-") && zoneId.length() > wh.getCode().length() + 1) {
                zoneLocations = Set.of(); // legacy id of this warehouse for a zone without locations: empty sheet
            } else {
                throw new ValidationException("STOCKTAKE_INVALID", "Zone does not belong to the warehouse",
                        List.of(new FieldViolation("zoneId", "STOCKTAKE_INVALID", zoneId)));
            }
        }
        Set<UUID> inZone = zoneLocations;
        List<Batch> scope = batches.findByWarehouseIdIn(List.of(wh.getId())).stream()
                .filter(b -> company.equals(b.getSellerCompanyId()) && b.getOnHand() > 0)
                .filter(b -> inZone == null || inZone.contains(b.getLocationId()))
                .sorted(Comparator.comparing(Batch::getLocation).thenComparing(Batch::getBatchNo))
                .toList();
        Map<UUID, ProductInfo> products = refs.products(scope.stream().map(Batch::getOfferId).collect(Collectors.toSet()));
        Stocktake s = new Stocktake();
        s.setId(UUID.randomUUID());
        s.setOwnerCompanyId(company);
        s.setWarehouseId(wh.getId());
        planUsage.countUserDocument(company);
        s.setNumber(sequences.next(wh.getId(), wh.getCode(), "INW"));
        s.setZoneId(zoneId);
        s.setBlind(in.blind() == null || in.blind());
        s.setCounterName(in.counterName() == null ? "" : in.counterName().trim());
        s.setStatus(COUNTING);
        s.setPositions(scope.size());
        s.setStartedAt(clock.instant());
        s.setStartedBy(Caller.actor());
        stocktakes.save(s);
        List<StocktakeLine> lines = new ArrayList<>();
        for (int i = 0; i < scope.size(); i++) {
            Batch b = scope.get(i);
            StocktakeLine l = new StocktakeLine();
            l.setId(UUID.randomUUID());
            l.setStocktakeId(s.getId());
            l.setLineNo(i + 1);
            l.setBatchId(b.getId());
            l.setLocation(b.getLocation());
            l.setBatchNo(b.getBatchNo());
            ProductInfo p = products.get(b.getOfferId());
            l.setProductName(p == null ? "" : p.name());
            l.setExpected(b.getOnHand());
            l.setUnitCost(b.getUnitCost());
            lines.add(l);
        }
        lines.forEach(em::persist);
        return view(s, lines);
    }

    /** SCR-312.01: stores the counts; the sheet becomes COUNTED once every line has one. */
    @Transactional
    public StocktakeView saveCounts(String idOrNumber, Map<String, Integer> counts) {
        Stocktake s = lock(idOrNumber, OPEN, COUNTING);
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        Map<String, StocktakeLine> byId = lines.stream().collect(Collectors.toMap(l -> l.getId().toString(), l -> l));
        Instant now = clock.instant();
        for (Map.Entry<String, Integer> e : (counts == null ? Map.<String, Integer>of() : counts).entrySet()) {
            StocktakeLine line = byId.get(e.getKey());
            if (line == null) {
                throw new ValidationException("STOCKTAKE_INVALID", "Unknown line " + e.getKey(),
                        List.of(new FieldViolation("lineId", "STOCKTAKE_INVALID", e.getKey())));
            }
            if (e.getValue() == null || e.getValue() < 0) {
                throw new ValidationException("STOCKTAKE_INVALID", "Counted quantity must be zero or positive",
                        List.of(new FieldViolation("lineId", "STOCKTAKE_INVALID", e.getKey())));
            }
            line.setCounted(e.getValue());
            line.setCountedAt(now);
        }
        s.setStatus(lines.stream().allMatch(l -> l.getCounted() != null) ? COUNTED : COUNTING);
        return view(s, lines);
    }

    /** SCR-312.02: lines above the tolerance (or one line) go back to COUNTING. */
    @Transactional
    public StocktakeView recount(String idOrNumber, String lineId) {
        Stocktake s = lock(idOrNumber, COUNTING, COUNTED);
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        Map<UUID, String> reserved = reservedOrders(lines);
        if (lineId != null && !lineId.isBlank()) {
            StocktakeLine line = line(lines, lineId);
            line.setCounted(null);
            line.setRecounted(true);
        } else {
            for (StocktakeLine l : lines) {
                String state = state(l, reserved.containsKey(l.getBatchId()));
                if (Set.of("RECOUNT", "RESERVED", "CONFIRMED").contains(state)) {
                    l.setCounted(null);
                    l.setRecounted(true);
                }
            }
        }
        if (lines.stream().anyMatch(l -> l.getCounted() == null)) {
            s.setStatus(COUNTING);
        }
        return view(s, lines);
    }

    /**
     * Row action on a „Rezerwacja” line: the open reservation lines on the short batch move to other batches of the
     * same offer in the same warehouse (FEFO), both sides under the batch row locks.
     */
    @Transactional
    public StocktakeView moveReservation(String idOrNumber, String lineId) {
        Stocktake s = lock(idOrNumber, COUNTING, COUNTED);
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        StocktakeLine line = line(lines, lineId);
        UUID offerId = queries.batchOwners(List.of(line.getBatchId())).stream().map(r -> (UUID) r[1]).findFirst()
                .orElseThrow(() -> new NotFoundException("Batch not found"));
        Locked locked = ledger.lockOffers(List.of(offerId));
        Batch source = locked.byId(line.getBatchId()).orElseThrow(() -> new NotFoundException("Batch not found"));
        List<ReservationLine> open = reservationLines.openOnBatch(source.getId(), ReservationLineRepository.HOLDING);
        int needed = open.stream().mapToInt(ReservationLine::open).sum();
        List<Batch> targets = locked.inWarehouse(source.getWarehouseId(), offerId).stream()
                .filter(b -> !b.getId().equals(source.getId()) && b.available() > 0 && !"CONSUMED".equals(b.getStatus()))
                .sorted(Comparator.comparing(Batch::getExpiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Batch::getReceivedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Batch::getId))
                .toList();
        int capacity = targets.stream().mapToInt(Batch::available).sum();
        if (needed > capacity) {
            throw new ConflictException("STOCKTAKE_RESERVATION_NOT_MOVABLE",
                    "Other batches of the product hold only " + capacity + " of the " + needed + " reserved units");
        }
        Map<UUID, Integer> free = new HashMap<>();
        targets.forEach(t -> free.put(t.getId(), t.available()));
        for (ReservationLine r : open) {
            int remaining = r.open();
            for (Batch t : targets) {
                if (remaining == 0) {
                    break;
                }
                int take = Math.min(remaining, free.get(t.getId()));
                if (take == 0) {
                    continue;
                }
                free.put(t.getId(), free.get(t.getId()) - take);
                if (r.getConsumedQty() == 0 && take == r.getQty()) {
                    r.setBatchId(t.getId());
                } else {
                    r.setQty(r.getQty() - take);
                    ReservationLine moved = new ReservationLine();
                    moved.setId(UUID.randomUUID());
                    moved.setReservationId(r.getReservationId());
                    moved.setOfferId(r.getOfferId());
                    moved.setBatchId(t.getId());
                    moved.setWarehouseId(t.getWarehouseId());
                    moved.setQty(take);
                    em.persist(moved);
                }
                source.setReserved(source.getReserved() - take);
                t.setReserved(t.getReserved() + take);
                remaining -= take;
            }
        }
        line.setRecounted(true);
        return view(s, lines);
    }

    /**
     * DLG-309: 409 STOCKTAKE_SHORTAGE_RESERVED while a shortage would cut into reserved stock; otherwise the INW
     * document is created and the batch quantities are corrected (batch card INW lines).
     */
    @Transactional
    public StocktakeView post(String idOrNumber) {
        Stocktake s = lock(idOrNumber, COUNTED);
        UUID company = s.getOwnerCompanyId();
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        List<StocktakeLine> diffs = lines.stream().filter(l -> l.getCounted() != null && l.diff() != 0).toList();
        Map<UUID, UUID> offerOf = new HashMap<>();
        if (!diffs.isEmpty()) {
            queries.batchOwners(diffs.stream().map(StocktakeLine::getBatchId).toList())
                    .forEach(r -> offerOf.put((UUID) r[0], (UUID) r[1]));
        }
        Locked locked = ledger.lockOffers(new LinkedHashSet<>(offerOf.values()));
        Map<UUID, String> reserved = reservedOrders(diffs);
        for (StocktakeLine l : diffs) {
            Batch b = locked.byId(l.getBatchId()).orElse(null);
            if (b != null && l.diff() < 0 && b.getOnHand() + l.diff() < b.getReserved()) {
                throw new DomainException("STOCKTAKE_SHORTAGE_RESERVED", HttpStatus.CONFLICT,
                        "Shortage on reserved stock of batch " + l.getBatchNo(), List.of(
                        new FieldViolation("qty", "STOCKTAKE_SHORTAGE_RESERVED", String.valueOf(-l.diff())),
                        new FieldViolation("batch", "STOCKTAKE_SHORTAGE_RESERVED", l.getBatchNo()),
                        new FieldViolation("order", "STOCKTAKE_SHORTAGE_RESERVED",
                                Objects.requireNonNullElse(reserved.get(l.getBatchId()), ""))));
            }
        }
        Instant now = clock.instant();
        Map<UUID, Warehouse> wh = refs.warehouses(company);
        StockDocument doc = new StockDocument();
        doc.setId(UUID.randomUUID());
        doc.setOwnerCompanyId(company);
        doc.setType("INW");
        doc.setNumber(s.getNumber());
        doc.setStatus(StockDocument.POSTED);
        doc.setWarehouseId(s.getWarehouseId());
        doc.setDocDate(LocalDate.now(clock.withZone(NexlifyTime.ZONE)));
        doc.setCounterparty("inwentaryzacja " + (s.getZoneId() == null ? "całego magazynu" : "strefy " + s.getZoneId()));
        doc.setStocktakeId(s.getId());
        doc.setCreatedAt(now);
        doc.setCreatedBy(Caller.actor());
        doc.setPostedAt(now);
        doc.setPostedBy(Caller.actor());
        Booking booking = new Booking(s.getNumber(), "INW", now, doc.getCounterparty(), "INW");
        List<StockDocumentLine> out = new ArrayList<>();
        List<Map<String, Object>> eventLines = new ArrayList<>();
        Map<UUID, ProductInfo> products = refs.products(new LinkedHashSet<>(offerOf.values()));
        BigDecimal total = BigDecimal.ZERO;
        for (StocktakeLine l : diffs) {
            Batch b = locked.byId(l.getBatchId()).orElse(null);
            if (b == null) {
                continue;
            }
            int newOnHand = Math.max(0, b.getOnHand() + l.diff());
            int delta = newOnHand - b.getOnHand();
            if (delta != 0) {
                ledger.adjust(b, delta, booking, false);
            }
            BigDecimal unitCost = new BigDecimal(Dec.money(l.getUnitCost()));
            BigDecimal value = unitCost.multiply(BigDecimal.valueOf(l.diff())).setScale(2, RoundingMode.HALF_UP);
            total = total.add(value);
            StockDocumentLine dl = new StockDocumentLine();
            dl.setId(UUID.randomUUID());
            dl.setDocumentId(doc.getId());
            dl.setLineNo(out.size() + 1);
            dl.setLineKey("l" + (out.size() + 1));
            dl.setOfferId(b.getOfferId());
            dl.setBatchId(b.getId());
            ProductInfo p = products.get(b.getOfferId());
            dl.setProductName(l.getProductName());
            dl.setShortName(l.getProductName());
            dl.setGtin(p == null ? null : p.gtin());
            dl.setUnit(p == null ? "szt." : p.baseUnitLabel());
            dl.setWeightKgPerUnit(p == null ? BigDecimal.ZERO : p.weightKg());
            dl.setBatchNo(l.getBatchNo());
            dl.setExpiresAt(b.getExpiresAt());
            dl.setQuantity(l.diff());
            dl.setPrice(l.getUnitCost());
            dl.setUnitCost(unitCost);
            dl.setValue(value);
            out.add(dl);
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("offerId", b.getOfferId());
            ev.put("batchNumber", b.getBatchNo());
            ev.put("qty", l.diff());
            ev.put("unitCostNet", l.getUnitCost().toPlainString());
            ev.put("reason", l.diff() < 0 ? "STOCKTAKE_SHORTAGE" : "STOCKTAKE_SURPLUS");
            eventLines.add(ev);
        }
        doc.setValue(total);
        docs.save(doc);
        docLines.saveAll(out);
        s.setStatus(POSTED);
        s.setPostedAt(now);
        s.setPostedBy(Caller.actor());
        s.setPostedDifferences(diffs.size());
        s.setPostedValue(total);
        s.setDocumentId(doc.getId());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("documentId", doc.getId());
        payload.put("number", doc.getNumber());
        payload.put("type", "INW");
        payload.put("stocktakeId", s.getId());
        payload.put("warehouseId", s.getWarehouseId());
        payload.put("lines", eventLines);
        payload.put("valueNet", Dec.money(total));
        events.emit("StockDocument", doc.getId(), StockEvents.STOCK_ADJUSTED, payload);
        ledger.refreshOfferCosts(offerOf.values());
        lowStock.check(company, diffs.stream().map(l -> locked.byId(l.getBatchId()).orElse(null))
                .filter(Objects::nonNull).map(b -> Map.entry(b.getOfferId(), b.getWarehouseId()))
                .collect(Collectors.toSet()));
        return view(s, lines, wh, Map.of());
    }

    // =================================================================== helpers

    private Stocktake lock(String idOrNumber, String... allowed) {
        UUID company = Caller.companyId();
        UUID id = Ids.uuidOrNull(idOrNumber);
        if (id == null) {
            id = stocktakes.idByNumber(company, idOrNumber).orElseThrow(() -> new NotFoundException("Stocktake not found"));
        }
        Stocktake s = stocktakes.lockById(id).filter(x -> company.equals(x.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("Stocktake not found"));
        if (!List.of(allowed).contains(s.getStatus())) {
            throw new ConflictException("STOCKTAKE_INVALID_TRANSITION", "Stocktake is " + s.getStatus());
        }
        return s;
    }

    private static StocktakeLine line(List<StocktakeLine> lines, String lineId) {
        return lines.stream().filter(l -> l.getId().toString().equals(lineId)).findFirst()
                .orElseThrow(() -> new NotFoundException("Stocktake line not found"));
    }

    /** Batch → first order (id) holding an open reservation on it. */
    private Map<UUID, String> reservedOrders(List<StocktakeLine> lines) {
        Set<UUID> ids = lines.stream().map(StocktakeLine::getBatchId).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> out = new HashMap<>();
        for (Object[] row : queries.reservedOrders(ids, ReservationLineRepository.HOLDING)) {
            out.putIfAbsent((UUID) row[0], String.valueOf(row[1]));
        }
        return out;
    }

    private StocktakeView view(Stocktake s) {
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        return view(s, lines);
    }

    private StocktakeView view(Stocktake s, List<StocktakeLine> lines) {
        Map<UUID, String> reserved = POSTED.equals(s.getStatus()) ? Map.of() : reservedOrders(lines);
        return view(s, lines, refs.warehouses(s.getOwnerCompanyId()), reserved);
    }

    private static StocktakeView view(Stocktake s, List<StocktakeLine> lines, Map<UUID, Warehouse> wh,
                                      Map<UUID, String> reserved) {
        Warehouse w = wh.get(s.getWarehouseId());
        boolean posted = POSTED.equals(s.getStatus());
        return new StocktakeView(
                s.getId().toString(),
                s.getNumber(),
                w == null ? "" : w.getCode(),
                s.getZoneId(),
                s.getStartedAt().toString(),
                s.getPositions(),
                s.getCounterName(),
                s.isBlind(),
                s.getStatus(),
                lines.stream().map(l -> new StocktakeLineView(l.getId().toString(), l.getLocation(), l.getBatchNo(),
                        l.getProductName(), l.getExpected(), l.getCounted(), l.isRecounted() ? Boolean.TRUE : null,
                        Dec.money(l.getUnitCost()), posted ? null : reserved.get(l.getBatchId()))).toList(),
                posted ? new PostedTotals(s.getPostedDifferences() == null ? 0 : s.getPostedDifferences(),
                        Dec.money(s.getPostedValue() == null ? BigDecimal.ZERO : s.getPostedValue())) : null);
    }

    private com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage;

    @org.springframework.beans.factory.annotation.Autowired
    void setPlanUsage(com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage) {
        this.planUsage = planUsage;
    }
}
