package com.marianciuc.nexifly.inventory.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
import com.marianciuc.nexifly.inventory.common.Chunks;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.AddStocktakeLineInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.PostedTotals;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StartStocktakeInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StocktakeLineView;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StocktakeView;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Booking;
import com.marianciuc.nexifly.inventory.documents.StockLedger.Locked;
import com.marianciuc.nexifly.inventory.documents.StocktakeCompensations.Compensation;
import com.marianciuc.nexifly.inventory.documents.StockRefs.ProductInfo;
import com.marianciuc.nexifly.inventory.location.LocationService;
import com.marianciuc.nexifly.inventory.location.WarehouseLocation;
import com.marianciuc.nexifly.inventory.location.WarehouseZone;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductLock;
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
    /** Reason on the INW lines of an accepted mix-up pair. */
    static final String MIXUP = "STOCKTAKE_MIXUP";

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

    /** Accepted mix-up pairs (port implemented in {@code mixup}); without it every line posts as an ordinary one. */
    private StocktakeCompensations compensations;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCompensations(StocktakeCompensations compensations) {
        this.compensations = compensations;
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
            l.setProductId(b.getOfferId());
            l.setLocationId(b.getLocationId());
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
                String state = state(l, l.getBatchId() != null && reserved.containsKey(l.getBatchId()));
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
        if (line.getBatchId() == null) {
            throw new ValidationException("STOCKTAKE_INVALID", "A line added during counting has no batch to move from",
                    List.of(new FieldViolation("lineId", "STOCKTAKE_INVALID", lineId)));
        }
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
     * A product found where the sheet has no line for it: the line is counted at once ({@code expected} 0) and a
     * surplus posts as a new batch of the product in the location. A product/location pair that already has a sheet
     * line (or stock) is {@code STOCKTAKE_INVALID}: the count belongs on that line.
     */
    @Transactional
    public StocktakeView addLine(String idOrNumber, AddStocktakeLineInput in) {
        Stocktake s = lock(idOrNumber, OPEN, COUNTING);
        UUID company = s.getOwnerCompanyId();
        UUID productId = in == null ? null : Ids.uuidOrNull(in.productId());
        UUID locationId = in == null ? null : Ids.uuidOrNull(in.locationId());
        List<FieldViolation> bad = new ArrayList<>();
        if (productId == null) {
            bad.add(new FieldViolation("productId", "STOCKTAKE_INVALID", "required"));
        }
        if (locationId == null) {
            bad.add(new FieldViolation("locationId", "STOCKTAKE_INVALID", "required"));
        }
        if (in == null || in.counted() == null || in.counted() < 1) {
            bad.add(new FieldViolation("counted", "STOCKTAKE_INVALID", "must be at least 1"));
        }
        if (!bad.isEmpty()) {
            throw new ValidationException("STOCKTAKE_INVALID", "Product, location and a counted quantity are required", bad);
        }
        ProductLock.forReceipt(em, company, productId); // 404 PRODUCT_NOT_FOUND: foreign, unknown or archived
        WarehouseLocation place = locations.require(company, s.getWarehouseId(), locationId); // 404 LOCATION_NOT_FOUND
        if (s.getZoneId() != null) {
            Optional<WarehouseZone> zone = locations.zoneOfScope(s.getWarehouseId(), refs.warehouses(company)
                    .get(s.getWarehouseId()).getCode(), s.getZoneId());
            if (zone.isPresent() && !locations.locationIdsOf(zone.get().getId()).contains(locationId)) {
                throw new ValidationException("STOCKTAKE_INVALID", "Location is outside the zone of the stocktake",
                        List.of(new FieldViolation("locationId", "STOCKTAKE_INVALID", "outside zone")));
            }
        }
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        boolean onSheet = lines.stream()
                .anyMatch(l -> productId.equals(l.getProductId()) && locationId.equals(l.getLocationId()));
        Number stored = (Number) em.createNativeQuery(
                        "SELECT count(*) FROM batches WHERE offer_id = :p AND location_id = :l AND on_hand > 0")
                .setParameter("p", productId).setParameter("l", locationId).getSingleResult();
        if (onSheet || stored.intValue() > 0) {
            throw new ValidationException("STOCKTAKE_INVALID", "The product is already counted in this location",
                    List.of(new FieldViolation("productId", "STOCKTAKE_INVALID", "already on the sheet")));
        }
        BigDecimal cost = (BigDecimal) em.createNativeQuery("SELECT unit_cost FROM products WHERE id = :p")
                .setParameter("p", productId).getSingleResult();
        String name = (String) em.createNativeQuery("SELECT name FROM products WHERE id = :p")
                .setParameter("p", productId).getSingleResult();
        Instant now = clock.instant();
        StocktakeLine l = new StocktakeLine();
        l.setId(UUID.randomUUID());
        l.setStocktakeId(s.getId());
        l.setLineNo(lines.stream().mapToInt(StocktakeLine::getLineNo).max().orElse(0) + 1);
        l.setProductId(productId);
        l.setLocationId(locationId);
        l.setLocation(place.getCode());
        l.setBatchNo("");
        l.setProductName(name);
        l.setExpected(0);
        l.setCounted(in.counted());
        l.setCountedAt(now);
        l.setUnitCost(cost == null ? BigDecimal.ZERO : cost);
        l.setAdded(true);
        l.setAddedBy(Caller.actor());
        l.setAddedAt(now);
        em.persist(l);
        lines.add(l);
        s.setPositions(s.getPositions() + 1);
        return view(s, lines);
    }

    /** One planned INW line: the part of a stocktake line that is a mix-up compensation, or the ordinary rest. */
    private record Segment(StocktakeLine line, int qty, int pair) {
    }

    /**
     * Splits the stocktake lines into document segments: for each accepted pair (in the order of the port) the
     * compensated quantity {@code min(shortage left, surplus left)} is taken from the shortage product's negative lines
     * and the surplus product's positive lines (sheet order); the rest of every line stays an ordinary segment
     * ({@code pair} = -1). Counts changed after the decision simply shrink or cancel the compensation.
     */
    private List<List<Segment>> segments(List<StocktakeLine> diffs, List<Compensation> pairs) {
        Map<UUID, Integer> net = new HashMap<>();
        diffs.forEach(l -> net.merge(l.getProductId(), l.diff(), Integer::sum));
        Map<StocktakeLine, Integer> left = new java.util.IdentityHashMap<>();
        diffs.forEach(l -> left.put(l, Math.abs(l.diff())));
        Map<StocktakeLine, List<Segment>> compensated = new java.util.IdentityHashMap<>();
        for (int i = 0; i < pairs.size(); i++) {
            UUID x = pairs.get(i).shortageProductId();
            UUID y = pairs.get(i).surplusProductId();
            int shortage = -Math.min(0, net.getOrDefault(x, 0));
            int surplus = Math.max(0, net.getOrDefault(y, 0));
            int c = Math.min(shortage, surplus);
            if (c <= 0) {
                continue;
            }
            net.merge(x, c, Integer::sum);
            net.merge(y, -c, Integer::sum);
            for (int side = 0; side < 2; side++) {
                UUID product = side == 0 ? x : y;
                int remaining = c;
                for (StocktakeLine l : diffs) {
                    if (remaining == 0) {
                        break;
                    }
                    if (!product.equals(l.getProductId()) || (side == 0) != (l.diff() < 0) || left.get(l) == 0) {
                        continue;
                    }
                    int take = Math.min(remaining, left.get(l));
                    left.merge(l, -take, Integer::sum);
                    compensated.computeIfAbsent(l, k -> new ArrayList<>()).add(new Segment(l, take, i));
                    remaining -= take;
                }
            }
        }
        List<List<Segment>> out = new ArrayList<>();
        for (StocktakeLine l : diffs) {
            List<Segment> segs = new ArrayList<>(compensated.getOrDefault(l, List.of()));
            if (left.get(l) > 0) {
                segs.add(new Segment(l, left.get(l), -1));
            }
            out.add(segs);
        }
        return out;
    }

    /**
     * DLG-309: 409 STOCKTAKE_SHORTAGE_RESERVED while a shortage would cut into reserved stock; otherwise the INW
     * document is created and the batch quantities are corrected (batch card INW lines). Lines added during counting
     * are received into new batches; the pairs the user accepted as mix-ups post as compensated lines of the document.
     * The low-stock check runs once, after every line.
     */
    @Transactional
    public StocktakeView post(String idOrNumber) {
        Stocktake s = lock(idOrNumber, COUNTED);
        UUID company = s.getOwnerCompanyId();
        List<StocktakeLine> lines = stocktakeLines.findByStocktakeIdOrderByLineNo(s.getId());
        List<StocktakeLine> diffs = lines.stream().filter(l -> l.getCounted() != null && l.diff() != 0).toList();
        List<StocktakeLine> ofBatches = diffs.stream().filter(l -> l.getBatchId() != null).toList();
        Set<UUID> addedProducts = diffs.stream().filter(l -> l.getBatchId() == null).map(StocktakeLine::getProductId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, UUID> offerOf = new HashMap<>();
        if (!ofBatches.isEmpty()) {
            for (List<UUID> chunk : Chunks.of(ofBatches.stream().map(StocktakeLine::getBatchId).toList())) {
                queries.batchOwners(chunk).forEach(r -> offerOf.put((UUID) r[0], (UUID) r[1]));
            }
        }
        Set<UUID> productIds = new LinkedHashSet<>(offerOf.values());
        productIds.addAll(addedProducts);
        Locked locked = ledger.lockOffers(productIds);
        Map<UUID, String> reserved = reservedOrders(ofBatches);
        for (StocktakeLine l : ofBatches) {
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
        // lines added during counting: the product and the location must still be usable, else the user must act.
        // One statement locks the products (FOR SHARE, id order) and one loads the locations.
        Map<UUID, WarehouseLocation> places = new HashMap<>();
        List<StocktakeLine> added = diffs.stream().filter(l -> l.getBatchId() == null).toList();
        if (!added.isEmpty()) {
            Set<UUID> usableProducts = usableProducts(company, added);
            Map<UUID, WarehouseLocation> activeLocations = locations.activeOf(company, s.getWarehouseId(),
                    added.stream().map(StocktakeLine::getLocationId).collect(Collectors.toSet()));
            for (StocktakeLine l : added) {
                if (!usableProducts.contains(l.getProductId())) {
                    throw unusable(l, "its product is archived or no longer exists; recount the line to 0 or unarchive the product");
                }
                WarehouseLocation place = activeLocations.get(l.getLocationId());
                if (place == null) {
                    throw unusable(l, "its location is deactivated or no longer exists; recount the line to 0 or restore the location");
                }
                places.put(l.getId(), place);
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
        if (!addedProducts.isEmpty()) { // receipts of the added lines: products locked once, low-stock check below
            ledger.prepareReceipts(locked, company, s.getWarehouseId(), addedProducts);
        }
        refreshHintsContained(s.getId());
        List<StocktakeCompensations.Compensation> pairs = compensations == null ? List.of()
                : compensations.acceptedFor(s.getId());
        List<List<Segment>> plan = segments(diffs, pairs);
        List<StockDocumentLine> out = new ArrayList<>();
        List<Map<String, Object>> eventLines = new ArrayList<>();
        Map<UUID, ProductInfo> products = new HashMap<>();
        for (List<UUID> chunk : Chunks.of(productIds)) {
            products.putAll(refs.products(chunk));
        }
        Map<Integer, List<StockDocumentLine>> shortageOf = new HashMap<>();
        Map<Integer, List<StockDocumentLine>> surplusOf = new HashMap<>();
        Set<Map.Entry<UUID, UUID>> touched = new LinkedHashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < diffs.size(); i++) {
            StocktakeLine l = diffs.get(i);
            Batch b;
            if (l.getBatchId() == null) {
                b = ledger.receive(locked, new StockLedger.Receipt(company, l.getProductId(), s.getWarehouseId(),
                        addedBatchNo(s, l), null, places.get(l.getId()).getCode(), l.diff(), l.getUnitCost(), s.getNumber(), ""), booking);
                l.setBatchId(b.getId()); // the added line now points at the batch it created
            } else {
                b = locked.byId(l.getBatchId()).orElse(null);
                if (b == null) {
                    continue;
                }
                int newOnHand = Math.max(0, b.getOnHand() + l.diff());
                int delta = newOnHand - b.getOnHand();
                if (delta != 0) {
                    ledger.adjust(b, delta, booking, false);
                }
            }
            touched.add(Map.entry(b.getOfferId(), b.getWarehouseId()));
            BigDecimal unitCost = new BigDecimal(Dec.money(l.getUnitCost()));
            ProductInfo p = products.get(b.getOfferId());
            for (Segment seg : plan.get(i)) {
                int signed = l.diff() < 0 ? -seg.qty() : seg.qty();
                BigDecimal value = unitCost.multiply(BigDecimal.valueOf(signed)).setScale(2, RoundingMode.HALF_UP);
                total = total.add(value);
                StockDocumentLine dl = new StockDocumentLine();
                dl.setId(UUID.randomUUID());
                dl.setDocumentId(doc.getId());
                dl.setLineNo(out.size() + 1);
                dl.setLineKey("l" + (out.size() + 1));
                dl.setOfferId(b.getOfferId());
                dl.setBatchId(b.getId());
                dl.setProductName(l.getProductName());
                dl.setShortName(l.getProductName());
                dl.setGtin(p == null ? null : p.gtin());
                dl.setUnit(p == null ? "szt." : p.baseUnitLabel());
                dl.setWeightKgPerUnit(p == null ? BigDecimal.ZERO : p.weightKg());
                dl.setBatchNo(b.getBatchNo());
                dl.setExpiresAt(b.getExpiresAt());
                dl.setQuantity(signed);
                dl.setPrice(l.getUnitCost());
                dl.setUnitCost(unitCost);
                dl.setValue(value);
                if (seg.pair() >= 0) {
                    dl.setReason(MIXUP);
                    (signed < 0 ? shortageOf : surplusOf).computeIfAbsent(seg.pair(), k -> new ArrayList<>()).add(dl);
                }
                out.add(dl);
            }
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("offerId", b.getOfferId());
            ev.put("batchNumber", b.getBatchNo());
            ev.put("qty", l.diff());
            ev.put("unitCostNet", l.getUnitCost().toPlainString());
            ev.put("reason", l.diff() < 0 ? "STOCKTAKE_SHORTAGE" : "STOCKTAKE_SURPLUS");
            eventLines.add(ev);
        }
        // the lines of a compensated pair point to each other (every shortage line to the first surplus line and back)
        shortageOf.forEach((pair, shortages) -> {
            StockDocumentLine firstSurplus = surplusOf.get(pair).getFirst();
            shortages.forEach(x -> x.setLinkedLineId(firstSurplus.getId()));
            surplusOf.get(pair).forEach(y -> y.setLinkedLineId(shortages.getFirst().getId()));
        });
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
        ledger.refreshOfferCosts(touched.stream().map(Map.Entry::getKey).collect(Collectors.toCollection(LinkedHashSet::new)));
        lowStock.check(company, touched);
        return view(s, lines, wh, Map.of());
    }

    /**
     * Builds the stocktake's hints so they exist even if nobody opened them. Hints must never block a stock document:
     * the refresh runs inside a JDBC savepoint of the posting's own transaction (the JPA transaction manager does not
     * allow Spring-managed nested transactions, so the savepoint is set on the connection the transaction holds). A
     * plain try/catch would not do: after a SQL error PostgreSQL aborts the whole transaction, only a rollback to the
     * savepoint revives it. A {@code REQUIRES_NEW} transaction was rejected on purpose: it would not see the stocktake's
     * uncommitted lines and would wait for the stocktake row lock that the posting holds. A failure is logged and
     * posting goes on with the pairs accepted so far.
     */
    private void refreshHintsContained(UUID stocktakeId) {
        if (compensations == null) {
            return;
        }
        em.flush(); // nothing pending may fail inside the savepoint
        try {
            plainJdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
                java.sql.Savepoint savepoint = connection.setSavepoint();
                try {
                    compensations.refreshFor(stocktakeId);
                    connection.releaseSavepoint(savepoint);
                } catch (RuntimeException e) {
                    connection.rollback(savepoint);
                    throw e;
                }
                return null;
            });
        } catch (RuntimeException e) {
            System.getLogger(StocktakeService.class.getName()).log(System.Logger.Level.WARNING,
                    "Mix-up hints of stocktake " + stocktakeId + " not refreshed, posting goes on: " + e.getMessage());
        }
    }

    /** Locks the products of the added lines (one statement, id order) and returns the usable (existing, ACTIVE) ones. */
    @SuppressWarnings("unchecked")
    private Set<UUID> usableProducts(UUID company, List<StocktakeLine> added) {
        Set<UUID> ids = added.stream().map(StocktakeLine::getProductId).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<UUID> usable = new HashSet<>();
        for (List<UUID> chunk : Chunks.of(ids.stream().sorted().toList())) {
            List<Object[]> rows = em.createNativeQuery(
                            "SELECT id, status FROM products WHERE company_id = :company AND id IN (:ids) ORDER BY id FOR SHARE")
                    .setParameter("company", company).setParameter("ids", chunk).getResultList();
            rows.stream().filter(r -> !Product.ARCHIVED.equals(r[1])).forEach(r -> usable.add((UUID) r[0]));
        }
        return usable;
    }

    private org.springframework.jdbc.core.JdbcTemplate plainJdbc;

    @org.springframework.beans.factory.annotation.Autowired
    void setJdbcTemplate(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.plainJdbc = jdbc;
    }

    private static ValidationException unusable(StocktakeLine l, String why) {
        return new ValidationException("STOCKTAKE_INVALID",
                "Line " + l.getLineNo() + " (" + l.getProductName() + " in " + l.getLocation() + "): " + why,
                List.of(new FieldViolation("lineId", "STOCKTAKE_INVALID", l.getId().toString())));
    }

    /** Batch number of the batch an added line is received into: unique per stocktake line, within the column's 64. */
    private static String addedBatchNo(Stocktake s, StocktakeLine l) {
        String suffix = "-" + l.getLineNo();
        String base = "INW " + s.getNumber();
        return base.substring(0, Math.min(base.length(), 64 - suffix.length())) + suffix;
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
        Set<UUID> ids = lines.stream().map(StocktakeLine::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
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
                        Dec.money(l.getUnitCost()),
                        posted || l.getBatchId() == null ? null : reserved.get(l.getBatchId()),
                        l.getProductId() == null ? null : l.getProductId().toString(),
                        l.isAdded() ? Boolean.TRUE : null, l.getAddedBy(),
                        l.getAddedAt() == null ? null : l.getAddedAt().toString())).toList(),
                posted ? new PostedTotals(s.getPostedDifferences() == null ? 0 : s.getPostedDifferences(),
                        Dec.money(s.getPostedValue() == null ? BigDecimal.ZERO : s.getPostedValue())) : null);
    }

    private com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage;

    @org.springframework.beans.factory.annotation.Autowired
    void setPlanUsage(com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage) {
        this.planUsage = planUsage;
    }
}
