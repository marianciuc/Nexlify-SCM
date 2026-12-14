package com.marianciuc.nexifly.inventory.fulfilment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.BatchChangeInput;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.BatchOption;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.FulfillmentOrder;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.HandlingUnitView;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.PickInput;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentDtos.PickLine;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentOrder.Status;
import com.marianciuc.nexifly.inventory.product.ProductReads;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.LowStockMonitor;
import com.marianciuc.nexifly.inventory.stock.ReservationLine;
import com.marianciuc.nexifly.inventory.stock.ReservationLineRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.transfer.StockSupport;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Picking queue of the seller's paid orders (SCR-316/317, DLG-313/314; vault 48 §2 steps 7–9). Built lazily from
 * CONFIRMED reservations (lines and FEFO batches) enriched with order metadata from order-events.
 */
@Service
public class FulfilmentService {

    static final String AGGREGATE = "FulfilmentOrder";
    static final String TOPIC = "inventory-events";
    /** Pallet tare added to the packed goods (kg). */
    static final BigDecimal PALLET_TARE_KG = BigDecimal.valueOf(25);

    private final FulfilmentOrderRepository orders;
    private final FulfilmentLineRepository lines;
    private final HandlingUnitRepository units;
    private final FulfilmentOrderRefRepository refs;
    private final ReservationLineRepository reservationLines;
    private final BatchRepository batches;
    private final StockSupport support;
    private final ProductReads productReads;
    private final OutboxWriter outbox;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final Clock clock;

    private LowStockMonitor lowStock;

    /** Setter injection keeps the constructor unchanged. */
    @org.springframework.beans.factory.annotation.Autowired
    void setLowStock(LowStockMonitor lowStock) {
        this.lowStock = lowStock;
    }

    public FulfilmentService(FulfilmentOrderRepository orders, FulfilmentLineRepository lines,
                             HandlingUnitRepository units, FulfilmentOrderRefRepository refs,
                             ReservationLineRepository reservationLines, BatchRepository batches,
                             StockSupport support, OutboxWriter outbox, JdbcTemplate jdbc, EntityManager em,
                             Clock clock, ProductReads productReads) {
        this.productReads = productReads;
        this.orders = orders;
        this.lines = lines;
        this.units = units;
        this.refs = refs;
        this.reservationLines = reservationLines;
        this.batches = batches;
        this.support = support;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.em = em;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- queue

    @Transactional
    public List<FulfillmentOrder> list() {
        UUID company = Caller.companyId();
        sync(company);
        List<FulfilmentOrder> list = new ArrayList<>(orders.findBySellerCompanyIdAndStatusNot(company, Status.CANCELLED));
        list.sort(Comparator.comparing(FulfilmentOrder::getCutoffAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(FulfilmentOrder::getOrderNumber, Comparator.reverseOrder()));
        return views(company, list);
    }

    /**
     * Creates queue rows for CONFIRMED (paid) reservations that have none yet and hides orders whose reservation
     * was released or expired. Idempotent (unique order × seller).
     */
    @Transactional
    public void sync(UUID company) {
        Instant now = clock.instant();
        jdbc.update("""
                UPDATE fulfilment_orders f SET status = 'CANCELLED', updated_at = ?
                FROM reservations r
                WHERE r.id = f.reservation_id AND f.seller_company_id = ? AND r.status IN ('RELEASED','EXPIRED')
                  AND f.status IN ('PAID','IN_PROCESSING')
                """, java.sql.Timestamp.from(now), company);
        List<Map<String, Object>> fresh = jdbc.queryForList("""
                SELECT r.id AS reservation_id, r.order_id FROM reservations r
                WHERE r.seller_company_id = ? AND r.status = 'CONFIRMED'
                  AND NOT EXISTS (SELECT 1 FROM fulfilment_orders f
                                  WHERE f.order_id = r.order_id AND f.seller_company_id = r.seller_company_id)
                """, company);
        for (Map<String, Object> row : fresh) {
            createFromReservation(company, (UUID) row.get("reservation_id"), (UUID) row.get("order_id"), now);
        }
    }

    private void createFromReservation(UUID company, UUID reservationId, UUID orderId, Instant now) {
        List<ReservationLine> rls = reservationLines.findByReservationId(reservationId).stream()
                .filter(l -> l.open() > 0).toList();
        if (rls.isEmpty()) {
            return;
        }
        FulfilmentOrderRef ref = refs.findById(orderId).orElse(null);
        if (ref != null && ref.isCancelled()) {
            return;
        }
        Map<UUID, Integer> qtyByWarehouse = new HashMap<>();
        rls.forEach(l -> qtyByWarehouse.merge(l.getWarehouseId(), l.open(), Integer::sum));
        UUID warehouseId = qtyByWarehouse.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        FulfilmentOrder o = new FulfilmentOrder();
        o.setId(UUID.randomUUID());
        o.setOrderId(orderId);
        o.setSellerCompanyId(company);
        o.setReservationId(reservationId);
        o.setOrderNumber(orderId.toString());
        o.setWarehouseId(warehouseId);
        o.setStatus(Status.PAID);
        o.setCreatedAt(now);
        o.setUpdatedAt(now);
        applyRef(o, ref, now);
        em.persist(o);
        int seq = 0;
        for (ReservationLine rl : rls) {
            FulfilmentLine l = new FulfilmentLine();
            l.setFulfilmentOrderId(o.getId());
            l.setSeq(++seq);
            l.setReservationLineId(rl.getId());
            l.setOfferId(rl.getOfferId());
            l.setBatchId(rl.getBatchId());
            l.setQuantity(rl.open());
            em.persist(l);
        }
    }

    /** Copies order metadata; defaults the delivery window to the next working day 08:00–16:00 (Warsaw). */
    void applyRef(FulfilmentOrder o, FulfilmentOrderRef ref, Instant now) {
        if (ref != null) {
            if (ref.getOrderNumber() != null) {
                o.setOrderNumber(ref.getOrderNumber());
            }
            o.setBuyerCompanyId(ref.getBuyerCompanyId());
            if (ref.getBuyerName() != null) {
                o.setBuyerName(ref.getBuyerName());
            }
            if (ref.getDeliveryStart() != null) {
                o.setDeliveryStart(ref.getDeliveryStart());
                o.setDeliveryEnd(ref.getDeliveryEnd() != null ? ref.getDeliveryEnd() : ref.getDeliveryStart());
            }
            if (ref.getDeliveryCity() != null) {
                o.setDeliveryCity(ref.getDeliveryCity());
            }
        }
        if (o.getDeliveryStart() == null) {
            LocalDate day = nextWorkingDay(LocalDate.now(clock.withZone(NexlifyTime.ZONE)));
            o.setDeliveryStart(day.atTime(8, 0).atZone(NexlifyTime.ZONE).toInstant());
            o.setDeliveryEnd(day.atTime(16, 0).atZone(NexlifyTime.ZONE).toInstant());
        }
        o.setCutoffAt(cutoffFor(o.getDeliveryStart()));
        o.setUpdatedAt(now);
    }

    /** Cut-off for D+1 planning: 14:00 of the working day before delivery. */
    static Instant cutoffFor(Instant deliveryStart) {
        LocalDate day = deliveryStart.atZone(NexlifyTime.ZONE).toLocalDate().minusDays(1);
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.minusDays(1);
        }
        return ZonedDateTime.of(day, LocalTime.of(14, 0), NexlifyTime.ZONE).toInstant();
    }

    static LocalDate nextWorkingDay(LocalDate from) {
        LocalDate day = from.plusDays(1);
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day;
    }

    // ---------------------------------------------------------------- commands

    /** SCR-317.02: confirm a pick (absolute picked quantity); first pick → IN_PROCESSING + FulfilmentStarted. */
    @Transactional
    public FulfillmentOrder pick(String orderRef, PickInput in) {
        UUID company = Caller.companyId();
        FulfilmentOrder o = lockOwn(company, orderRef);
        requireOpen(o);
        FulfilmentLine line = line(o, in == null ? null : in.lineId());
        int qty = in == null || in.quantity() == null ? -1 : in.quantity();
        if (qty < 0 || qty > line.getQuantity()) {
            throw new ValidationException("PICK_INVALID_QUANTITY",
                    "quantity must be between 0 and " + line.getQuantity(),
                    List.of(new FieldViolation("quantity", "PICK_INVALID_QUANTITY", String.valueOf(line.getQuantity()))));
        }
        if (qty < line.getPacked()) {
            throw new ConflictException("PICK_ALREADY_PACKED", "Units already packed: " + line.getPacked());
        }
        line.setPicked(qty);
        Instant now = clock.instant();
        if (o.getStatus() == Status.PAID && qty > 0) {
            FulfilmentFsm.require(o.getStatus(), Status.IN_PROCESSING);
            o.setStatus(Status.IN_PROCESSING);
            o.setStartedAt(now);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("orderId", o.getOrderId());
            payload.put("orderNumber", o.getOrderNumber());
            payload.put("sellerCompanyId", o.getSellerCompanyId());
            payload.put("warehouseId", o.getWarehouseId());
            payload.put("startedAt", now);
            outbox.write(AGGREGATE, o.getOrderId(), TOPIC, "FulfilmentStarted", 1, company, payload);
        }
        o.setUpdatedAt(now);
        return view(company, o);
    }

    /**
     * DLG-313: re-points the line (and its reservation line) to another batch of the same offer in the same
     * warehouse; moves the reservation under row locks; marks the FEFO deviation.
     */
    @Transactional
    public FulfillmentOrder changeBatch(String orderRef, BatchChangeInput in) {
        UUID company = Caller.companyId();
        FulfilmentOrder o = lockOwn(company, orderRef);
        requireOpen(o);
        FulfilmentLine line = line(o, in == null ? null : in.lineId());
        if (in.batchNo() == null || in.batchNo().isBlank()) {
            throw new BadRequestException("batchNo is required");
        }
        if (line.getPicked() > 0) {
            throw new ConflictException("PICK_ALREADY_STARTED", "Line already picked; batch can no longer change");
        }
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<Batch> candidates = batches.findByOfferIdAndWarehouseId(line.getOfferId(), o.getWarehouseId());
        Batch target = candidates.stream().filter(b -> b.getBatchNo().equals(in.batchNo().trim())).findFirst()
                .orElseThrow(() -> new ConflictException("BATCH_ALREADY_CONSUMED", "Batch not available"));
        if (target.getId().equals(line.getBatchId())) {
            return view(company, o);
        }
        Map<UUID, Batch> locked = batches.lockByIds(List.of(line.getBatchId(), target.getId())).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Batch from = locked.get(line.getBatchId());
        Batch to = locked.get(target.getId());
        int qty = line.getQuantity();
        if (!support.usable(to, today) || to.available() < qty) {
            // 409 like every BATCH_ALREADY_CONSUMED (note 34 §7): the batch was used up / blocked meanwhile
            throw new ConflictException("BATCH_ALREADY_CONSUMED", "Batch not available");
        }
        from.setReserved(Math.max(0, from.getReserved() - qty));
        if (from.isRecalled()) {
            from.refreshStatus(); // the freed units of a recalled batch stay blocked (BL-50)
        }
        to.setReserved(to.getReserved() + qty);
        lowStock.check(company, java.util.Set.of(Map.entry(line.getOfferId(), o.getWarehouseId())));
        if (line.getReservationLineId() != null) {
            reservationLines.findById(line.getReservationLineId()).ifPresent(rl -> rl.setBatchId(to.getId()));
        }
        // FEFO reference: earliest-expiring usable batch that could hold the line (the old batch counts as freed).
        Batch fefo = candidates.stream()
                .map(b -> locked.getOrDefault(b.getId(), b))
                .filter(b -> support.usable(b, today) && (b.available() >= qty || b.getId().equals(to.getId())))
                .min(StockSupport.FEFO).orElse(to);
        boolean isFefo = fefo.getId().equals(to.getId());
        line.setBatchId(to.getId());
        line.setFefo(isFefo);
        line.setDeviationReason(isFefo ? null : trim(in.reason()));
        o.setUpdatedAt(clock.instant());
        return view(company, o);
    }

    /** SCR-317.04: packs picked, not yet packed quantities into a new EUR pallet with a fresh SSCC. */
    @Transactional
    public FulfillmentOrder createHandlingUnit(String orderRef) {
        UUID company = Caller.companyId();
        FulfilmentOrder o = lockOwn(company, orderRef);
        requireOpen(o);
        List<FulfilmentLine> ls = lines.findByFulfilmentOrderIdOrderBySeqAsc(o.getId());
        List<FulfilmentLine> candidates = ls.stream().filter(l -> l.getPicked() > l.getPacked()).toList();
        if (candidates.isEmpty()) {
            throw new ValidationException("NOTHING_TO_PACK", "No picked lines left to pack");
        }
        List<UUID> packIds = candidates.stream().map(FulfilmentLine::getOfferId).distinct().toList();
        Map<UUID, BigDecimal> unitWeights = productReads.unitWeights(packIds);
        Map<UUID, String> names = productReads.names(packIds);
        BigDecimal weight = PALLET_TARE_KG;
        List<String> contents = new ArrayList<>();
        for (FulfilmentLine l : candidates) {
            int delta = l.getPicked() - l.getPacked();
            contents.add(shortName(names.getOrDefault(l.getOfferId(), "")) + " × " + delta);
            weight = weight.add(unitWeights.getOrDefault(l.getOfferId(), BigDecimal.ZERO).multiply(BigDecimal.valueOf(delta)));
            l.setPacked(l.getPicked());
        }
        Long serial = jdbc.queryForObject("SELECT nextval('sscc_serial_seq')", Long.class);
        HandlingUnit hu = new HandlingUnit();
        hu.setSscc(Sscc.of(0, Sscc.COMPANY_PREFIX, Objects.requireNonNull(serial)));
        hu.setFulfilmentOrderId(o.getId());
        hu.setType("EUR_PALLET");
        hu.setContents(String.join(" · ", contents));
        hu.setWeightKg(weight.setScale(0, RoundingMode.HALF_UP));
        hu.setCreatedAt(clock.instant());
        em.persist(hu);
        o.setUpdatedAt(clock.instant());
        return view(company, o);
    }

    /** DLG-314: ShipmentReady → READY_FOR_PLANNING (D+1 planning pool). */
    @Transactional
    public FulfillmentOrder markReady(String orderRef) {
        UUID company = Caller.companyId();
        FulfilmentOrder o = lockOwn(company, orderRef);
        if (o.getStatus() == Status.READY_FOR_PLANNING) {
            return view(company, o);
        }
        requireOpen(o);
        List<FulfilmentLine> ls = lines.findByFulfilmentOrderIdOrderBySeqAsc(o.getId());
        if (ls.stream().anyMatch(l -> "PENDING".equals(l.status()))) {
            throw invalidTransition(o, "Lines left to pick");
        }
        List<HandlingUnit> hus = units.findByFulfilmentOrderIdOrderByCreatedAtAsc(o.getId());
        if (hus.isEmpty()) {
            throw new ValidationException("HU_REQUIRED", "No handling units");
        }
        FulfilmentFsm.require(o.getStatus(), Status.READY_FOR_PLANNING);
        Instant now = clock.instant();
        o.setStatus(Status.READY_FOR_PLANNING);
        o.setReadyAt(now);
        o.setUpdatedAt(now);
        BigDecimal total = hus.stream().map(HandlingUnit::getWeightKg).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", o.getOrderId());
        payload.put("orderNumber", o.getOrderNumber());
        payload.put("sellerCompanyId", o.getSellerCompanyId());
        payload.put("buyerCompanyId", o.getBuyerCompanyId());
        payload.put("warehouseId", o.getWarehouseId());
        payload.put("units", hus.stream().map(h -> Map.of("sscc", h.getSscc(), "type", h.getType(),
                "weightKg", h.getWeightKg())).toList());
        payload.put("handlingUnits", hus.size());
        payload.put("weightKg", total);
        payload.put("deliveryWindow", Map.of("from", o.getDeliveryStart(), "to", o.getDeliveryEnd()));
        payload.put("readyAt", now);
        outbox.write(AGGREGATE, o.getOrderId(), TOPIC, "ShipmentReady", 1, company, payload);
        return view(company, o);
    }

    // ---------------------------------------------------------------- internals

    private FulfilmentOrder lockOwn(UUID company, String orderRef) {
        sync(company);
        UUID id = Ids.uuidOrNull(orderRef);
        FulfilmentOrder o = (id != null ? orders.findByOrderIdAndSellerCompanyId(id, company)
                : orders.findFirstByOrderNumberAndSellerCompanyId(orderRef == null ? "" : orderRef.trim(), company))
                .filter(x -> x.getStatus() != Status.CANCELLED)
                .orElseThrow(() -> new NotFoundException("Order not found"));
        return orders.lockById(o.getId()).orElseThrow();
    }

    private static void requireOpen(FulfilmentOrder o) {
        if (o.getStatus() != Status.PAID && o.getStatus() != Status.IN_PROCESSING) {
            throw invalidTransition(o, "Order is " + o.getStatus());
        }
    }

    /** 409 ORDER_INVALID_TRANSITION with {@code errors[{field: status}]} (UI interpolation). */
    private static DomainException invalidTransition(FulfilmentOrder o, String detail) {
        return new DomainException("ORDER_INVALID_TRANSITION", HttpStatus.CONFLICT, detail,
                List.of(new FieldViolation("status", "ORDER_INVALID_TRANSITION", o.getStatus().name())));
    }

    private FulfilmentLine line(FulfilmentOrder o, String lineId) {
        UUID id = Ids.uuidOrNull(lineId);
        return lines.findByFulfilmentOrderIdOrderBySeqAsc(o.getId()).stream().filter(l -> l.getId().equals(id))
                .findFirst().orElseThrow(() -> new NotFoundException("Pick line not found"));
    }

    private static String trim(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.trim();
        return v.length() > 255 ? v.substring(0, 255) : v;
    }

    /** Short name used in HU contents: product name up to the first comma, at most two words. */
    static String shortName(String productName) {
        String head = productName.split(",")[0].trim();
        String[] words = head.split("\\s+");
        return words.length <= 2 ? head : words[0] + " " + words[1];
    }

    private FulfillmentOrder view(UUID company, FulfilmentOrder o) {
        em.flush();
        return views(company, List.of(o)).getFirst();
    }

    private List<FulfillmentOrder> views(UUID company, List<FulfilmentOrder> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = list.stream().map(FulfilmentOrder::getId).toList();
        Map<UUID, List<FulfilmentLine>> linesByOrder = lines.findByFulfilmentOrderIdIn(ids).stream()
                .sorted(Comparator.comparingInt(FulfilmentLine::getSeq))
                .collect(Collectors.groupingBy(FulfilmentLine::getFulfilmentOrderId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, List<HandlingUnit>> unitsByOrder = units.findByFulfilmentOrderIdIn(ids).stream()
                .sorted(Comparator.comparing(HandlingUnit::getCreatedAt).thenComparing(HandlingUnit::getSscc))
                .collect(Collectors.groupingBy(HandlingUnit::getFulfilmentOrderId));
        List<UUID> offerIds = linesByOrder.values().stream().flatMap(List::stream).map(FulfilmentLine::getOfferId)
                .distinct().toList();
        Map<UUID, BigDecimal> unitWeights = productReads.unitWeights(offerIds);
        Map<UUID, String> names = productReads.names(offerIds);
        Map<UUID, Batch> allBatches = batches.findByOfferIdIn(offerIds).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        Map<UUID, String> wz = postedWz(list.stream().map(FulfilmentOrder::getOrderId).toList());
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<FulfillmentOrder> out = new ArrayList<>();
        for (FulfilmentOrder o : list) {
            List<PickLine> pls = new ArrayList<>();
            BigDecimal weight = BigDecimal.ZERO;
            for (FulfilmentLine l : linesByOrder.getOrDefault(o.getId(), List.of())) {
                Batch b = allBatches.get(l.getBatchId());
                String name = names.getOrDefault(l.getOfferId(), "");
                BigDecimal unitWeight = unitWeights.getOrDefault(l.getOfferId(), BigDecimal.ZERO);
                weight = weight.add(unitWeight.multiply(BigDecimal.valueOf(l.getQuantity())));
                List<BatchOption> options = allBatches.values().stream()
                        .filter(x -> x.getOfferId().equals(l.getOfferId()) && x.getWarehouseId().equals(o.getWarehouseId())
                                && (x.getOnHand() > 0 || x.getId().equals(l.getBatchId())))
                        .sorted(StockSupport.FEFO)
                        .map(x -> new BatchOption(x.getBatchNo(), date(x.getExpiresAt()), x.getLocation(),
                                x.available(), blockedReason(x, today)))
                        .toList();
                pls.add(new PickLine(l.getId().toString(), name, shortName(name), b == null ? "" : b.getBatchNo(),
                        b == null ? "" : date(b.getExpiresAt()), b == null ? "" : b.getLocation(), l.getQuantity(),
                        l.getPicked(), l.status(), l.isFefo(), l.getDeviationReason(), unitWeight.doubleValue(),
                        options));
            }
            List<HandlingUnitView> hus = unitsByOrder.getOrDefault(o.getId(), List.of()).stream()
                    .map(h -> new HandlingUnitView(Sscc.humanReadable(h.getSscc()), h.getType(), h.getContents(),
                            h.getWeightKg().doubleValue()))
                    .toList();
            String posted = wz.get(o.getOrderId());
            Warehouse w = wh.get(o.getWarehouseId());
            out.add(new FulfillmentOrder(o.getOrderId().toString(), o.getOrderNumber(), o.getBuyerName(),
                    w == null ? "" : w.getCode(), iso(o.getDeliveryStart()), iso(o.getDeliveryEnd()),
                    iso(o.getCutoffAt()), o.getStatus().name(), weight.setScale(0, RoundingMode.HALF_UP).longValue(),
                    pls, hus, posted != null ? posted : Objects.requireNonNullElse(o.getWzNumber(), ""),
                    posted != null ? "POSTED" : "DRAFT", o.getDeliveryCity()));
        }
        return out;
    }

    /** WZ documents already booked for the orders (ConsumeStock): orderId → document number. */
    private Map<UUID, String> postedWz(List<UUID> orderIds) {
        Map<UUID, String> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        String in = String.join(",", java.util.Collections.nCopies(orderIds.size(), "?"));
        jdbc.query("SELECT order_id, MIN(document_no) FROM batch_movements WHERE document_type = 'WZ' AND order_id IN ("
                + in + ") GROUP BY order_id", rs -> {
            out.put(rs.getObject(1, UUID.class), rs.getString(2));
        }, orderIds.toArray());
        return out;
    }

    private static String blockedReason(Batch b, LocalDate today) {
        if (b.getExpiresAt() != null && b.getExpiresAt().isBefore(today)) {
            return "przeterminowana";
        }
        if (b.isRecalled()) {
            return "wycofana" + (b.getRecallReason() == null || b.getRecallReason().isBlank() ? "" : " · " + b.getRecallReason());
        }
        if ("BLOCKED".equals(b.getStatus()) || (b.getBlocked() > 0 && b.available() == 0)) {
            return "zablokowana" + (b.getBlockReason() == null || b.getBlockReason().isBlank() ? "" : " · " + b.getBlockReason());
        }
        return null;
    }

    private static String date(LocalDate d) {
        return d == null ? "" : d.toString();
    }

    private static String iso(Instant i) {
        return i == null ? "" : i.toString();
    }
}
