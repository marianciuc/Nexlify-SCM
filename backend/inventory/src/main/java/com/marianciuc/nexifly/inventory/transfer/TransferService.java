package com.marianciuc.nexifly.inventory.transfer;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Dec;
import com.marianciuc.nexifly.inventory.common.DocumentNumbering;
import com.marianciuc.nexifly.inventory.common.LowStockCheck;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.transfer.StockTransfer.Status;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.CreateTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.DispatchTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.ReceiveTransferInput;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.Vehicle;
import com.marianciuc.nexifly.inventory.transfer.TransferDtos.WarehouseTransfer;
import com.marianciuc.nexifly.inventory.product.ProductLock;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inter-warehouse transfers (vault 39 §4.5–§4.6, 34 §4): create reserves the quantity on the source batches (FEFO),
 * dispatch books MM− (on hand leaves the source), receive books MM+ into a destination batch with the same batch
 * number, expiry and unit cost, cancel before dispatch releases the reservation.
 */
@Service
public class TransferService {

    public static final String TOPIC = "inventory-events";
    public static final String AGGREGATE = "StockTransfer";

    private final StockTransferRepository transfers;
    private final StockTransferLineRepository lines;
    private final BatchRepository batches;
    private final StockSupport support;
    private final DocumentNumbering numbering;
    private final OutboxWriter outbox;
    private final EntityManager em;
    private final Clock clock;
    private LowStockCheck lowStock;

    public TransferService(StockTransferRepository transfers, StockTransferLineRepository lines,
                           BatchRepository batches, StockSupport support, DocumentNumbering numbering,
                           OutboxWriter outbox, EntityManager em, Clock clock) {
        this.transfers = transfers;
        this.lines = lines;
        this.batches = batches;
        this.support = support;
        this.numbering = numbering;
        this.outbox = outbox;
        this.em = em;
        this.clock = clock;
    }

    /** Setter injection keeps the constructor (it appears in frozen ArchUnit cycle texts) unchanged. */
    @org.springframework.beans.factory.annotation.Autowired
    void setLowStock(LowStockCheck lowStock) {
        this.lowStock = lowStock;
    }

    // ---------------------------------------------------------------- queries

    @Transactional(readOnly = true)
    public List<WarehouseTransfer> list() {
        UUID company = Caller.companyId();
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        return transfers.findByOwnerCompanyIdOrderByCreatedAtDesc(company).stream().map(t -> view(t, wh)).toList();
    }

    @Transactional(readOnly = true)
    public WarehouseTransfer get(String idOrNumber) {
        UUID company = Caller.companyId();
        return view(find(company, idOrNumber), support.warehousesOf(company));
    }

    // ---------------------------------------------------------------- commands

    /** DLG-310: manual transfer request; 422 TRANSFER_NOT_INSERTABLE when no return trip can make the date. */
    @Transactional
    public WarehouseTransfer create(CreateTransferInput in) {
        UUID company = Caller.companyId();
        if (in == null) {
            throw new ValidationException("TRANSFER_INVALID", "Body is required");
        }
        Warehouse from = support.warehouseByCode(company, in.from())
                .orElseThrow(() -> new ValidationException("TRANSFER_WAREHOUSE_UNKNOWN", "Unknown source warehouse " + in.from()));
        Warehouse to = support.warehouseByCode(company, in.to())
                .orElseThrow(() -> new ValidationException("TRANSFER_WAREHOUSE_UNKNOWN", "Unknown destination warehouse " + in.to()));
        if (from.getId().equals(to.getId())) {
            throw new ValidationException("TRANSFER_SAME_WAREHOUSE", "Source and destination must differ");
        }
        int quantity = in.quantity() == null ? 0 : in.quantity();
        if (quantity <= 0) {
            throw new ValidationException("TRANSFER_INVALID_QUANTITY", "quantity must be positive");
        }
        LocalDate neededBy = parseDate(in.neededBy());
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        // A return leg is planned D+1 at the earliest (plan approved 16:00, pickup next morning): needs ≥ 2 days.
        if (neededBy.isBefore(today.plusDays(2))) {
            throw new ValidationException("TRANSFER_NOT_INSERTABLE", "No return trip available before the requested date");
        }
        UUID offerId = resolveOffer(company, from, in.productName(), in.offerId());
        BigDecimal price = in.price() == null || in.price().isBlank() ? null : Dec.parse(in.price(), "price");
        return view(open(company, from, to, offerId, quantity, neededBy, price, "MANUAL", null),
                support.warehousesOf(company));
    }

    /**
     * Opens a PROPOSED transfer and reserves its quantity on the source batches (FEFO). Shared with rebalance
     * accept. Must run in the caller's transaction.
     *
     * @throws ValidationException TRANSFER_INSUFFICIENT_STOCK when the source cannot release the quantity
     */
    @Transactional
    public StockTransfer open(UUID company, Warehouse from, Warehouse to, UUID offerId, int quantity,
                              LocalDate neededBy, BigDecimal agreedPrice, String source, UUID proposalId) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<UUID> ids = batches.findByOfferIdAndWarehouseId(offerId, from.getId()).stream().map(Batch::getId).toList();
        List<Batch> locked = ids.isEmpty() ? List.of() : batches.lockByIds(ids);
        List<Batch> fefo = locked.stream().filter(b -> support.usable(b, today) && b.available() > 0)
                .sorted(StockSupport.FEFO).toList();
        int left = quantity;
        List<Map.Entry<Batch, Integer>> allocation = new ArrayList<>();
        for (Batch b : fefo) {
            if (left == 0) {
                break;
            }
            int take = Math.min(left, b.available());
            allocation.add(new AbstractMap.SimpleEntry<>(b, take));
            left -= take;
        }
        if (left > 0) {
            throw new ValidationException("TRANSFER_INSUFFICIENT_STOCK",
                    "Source warehouse can release only " + (quantity - left) + " units");
        }
        StockTransfer t = new StockTransfer();
        t.setId(UUID.randomUUID());
        t.setOwnerCompanyId(company);
        planUsage.countUserDocument(company);
        t.setNumber(numbering.next(company, "MM"));
        t.setFromWarehouseId(from.getId());
        t.setToWarehouseId(to.getId());
        t.setOfferId(offerId);
        t.setProductName(support.productNames(List.of(offerId)).getOrDefault(offerId, ""));
        t.setQuantity(quantity);
        t.setStatus(Status.PROPOSED);
        t.setSource(source);
        t.setProposalId(proposalId);
        BigDecimal price = agreedPrice != null ? agreedPrice : TransferPricing.estimate(quantity);
        BigDecimal before = StockSupport.weightedCost(allocation);
        t.setPriceNet(price);
        t.setUnitCostBefore(before);
        t.setUnitCostAfter(TransferPricing.unitCostAfter(before, price, quantity));
        t.setNeededBy(neededBy);
        t.setCreatedAt(now);
        t.setCreatedBy(Caller.actor());
        t.setUpdatedAt(now);
        em.persist(t);
        int seq = 0;
        for (Map.Entry<Batch, Integer> a : allocation) {
            Batch b = a.getKey();
            b.setReserved(b.getReserved() + a.getValue());
            StockTransferLine line = new StockTransferLine();
            line.setTransferId(t.getId());
            line.setSeq(++seq);
            line.setSourceBatchId(b.getId());
            line.setQty(a.getValue());
            em.persist(line);
        }
        lowStock.check(company, java.util.Set.of(Map.entry(offerId, t.getFromWarehouseId())));
        return t;
    }

    /** Planned by logistics (ShipmentPlanned kind=TRANSFER) → SCHEDULED. */
    @Transactional
    public void schedule(UUID transferId, String tripNo, Instant scheduledAt, Instant eta) {
        StockTransfer t = transfers.lockById(transferId).orElse(null);
        if (t == null || !(t.getStatus() == Status.PROPOSED || t.getStatus() == Status.PLANNED)) {
            return;
        }
        t.setStatus(Status.SCHEDULED);
        t.setTripNo(tripNo);
        t.setScheduledAt(scheduledAt != null ? scheduledAt : clock.instant());
        t.setEta(eta);
        t.setUpdatedAt(clock.instant());
    }

    /** Goods leave the source (manual own transport or ShipmentPickedUp kind=TRANSFER): MM−, IN_TRANSIT. */
    @Transactional
    public WarehouseTransfer dispatch(String idOrNumber, DispatchTransferInput in) {
        UUID company = Caller.companyId();
        StockTransfer t = dispatch(find(company, idOrNumber).getId(), in);
        return view(t, support.warehousesOf(company));
    }

    @Transactional
    public StockTransfer dispatch(UUID transferId, DispatchTransferInput in) {
        StockTransfer t = transfers.lockById(transferId).orElseThrow(() -> new NotFoundException("Transfer not found"));
        if (t.getStatus() == Status.IN_TRANSIT) {
            return t; // redelivered pickup
        }
        requireStatus(t, StockTransfer.CANCELLABLE);
        Instant now = clock.instant();
        Map<UUID, Warehouse> wh = support.warehousesById(List.of(t.getFromWarehouseId(), t.getToWarehouseId()));
        String fromCode = wh.get(t.getFromWarehouseId()).getCode();
        String toCode = wh.get(t.getToWarehouseId()).getCode();
        String mmOut = "MM/" + fromCode + t.getNumber().substring(2);
        List<StockTransferLine> ls = lines.findByTransferIdOrderBySeqAsc(t.getId());
        Map<UUID, Batch> locked = lockSources(ls);
        List<Map<String, Object>> moved = new ArrayList<>();
        for (StockTransferLine l : ls) {
            Batch b = locked.get(l.getSourceBatchId());
            b.setReserved(b.getReserved() - l.getQty());
            b.setOnHand(b.getOnHand() - l.getQty());
            b.refreshStatus();
            support.movement(b, now, mmOut, "MM", "Przesunięcie do " + toCode + " · " + t.getNumber(), toCode, -l.getQty());
            moved.add(Map.of("batchId", b.getId(), "batchNumber", b.getBatchNo(), "qty", l.getQty(),
                    "unitCost", Dec.money(b.getUnitCost())));
        }
        t.setStatus(Status.IN_TRANSIT);
        t.setMmOut(mmOut);
        t.setIssuedAt(now);
        t.setDepartedAt(now);
        if (in != null) {
            if (in.tripNo() != null) {
                t.setTripNo(in.tripNo());
            }
            t.setDriverName(in.driverName() != null ? in.driverName() : t.getDriverName());
            t.setVehiclePlate(in.vehiclePlate() != null ? in.vehiclePlate() : t.getVehiclePlate());
            if (in.vehicleType() != null && List.of("VAN", "TRUCK", "SEMI").contains(in.vehicleType())) {
                t.setVehicleType(in.vehicleType());
            }
            if (in.eta() != null && !in.eta().isBlank()) {
                t.setEta(parseInstant(in.eta()));
            }
        }
        t.setUpdatedAt(now);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferId", t.getId());
        payload.put("number", t.getNumber());
        payload.put("ownerCompanyId", t.getOwnerCompanyId());
        payload.put("offerId", t.getOfferId());
        payload.put("fromWarehouseId", t.getFromWarehouseId());
        payload.put("toWarehouseId", t.getToWarehouseId());
        payload.put("qty", t.getQuantity());
        payload.put("documentNo", mmOut);
        payload.put("batches", moved);
        payload.put("dispatchedAt", now);
        outbox.write(AGGREGATE, t.getId(), TOPIC, "StockTransferDispatched", 1, t.getOwnerCompanyId(), payload);
        return t;
    }

    /** SCR-314.01/.02: receipt at the destination; lower quantity → RECEIVED_WITH_DISCREPANCY. */
    @Transactional
    public WarehouseTransfer receive(String idOrNumber, ReceiveTransferInput in) {
        UUID company = Caller.companyId();
        StockTransfer t = transfers.lockById(find(company, idOrNumber).getId()).orElseThrow();
        requireStatus(t, List.of(Status.IN_TRANSIT));
        int received = in == null || in.receivedQuantity() == null ? t.getQuantity() : in.receivedQuantity();
        if (received < 0 || received > t.getQuantity()) {
            throw new ValidationException("TRANSFER_INVALID_QUANTITY",
                    "receivedQuantity must be between 0 and " + t.getQuantity());
        }
        Instant now = clock.instant();
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        String fromCode = wh.get(t.getFromWarehouseId()).getCode();
        String toCode = wh.get(t.getToWarehouseId()).getCode();
        String mmIn = "MM/" + toCode + t.getNumber().substring(2);
        List<StockTransferLine> ls = lines.findByTransferIdOrderBySeqAsc(t.getId());
        Map<UUID, Batch> sources = batches.findAllById(ls.stream().map(StockTransferLine::getSourceBatchId).toList())
                .stream().collect(Collectors.toMap(Batch::getId, Function.identity()));
        int left = received;
        List<Map<String, Object>> landed = new ArrayList<>();
        for (StockTransferLine l : ls) {
            int r = Math.min(left, l.getQty());
            left -= r;
            l.setReceivedQty(r);
            if (r == 0) {
                continue;
            }
            Batch src = sources.get(l.getSourceBatchId());
            Batch dest = landInto(t, src, r, mmIn, now);
            l.setDestBatchId(dest.getId());
            support.movement(dest, now, mmIn, "MM", "Przesunięcie z " + fromCode + " · " + t.getNumber(), fromCode, r);
            landed.add(Map.of("batchId", dest.getId(), "batchNumber", dest.getBatchNo(), "qty", r));
        }
        t.setReceivedQuantity(received);
        t.setDiscrepancyNote(in == null ? null : blankToNull(in.note()));
        t.setStatus(received < t.getQuantity() ? Status.RECEIVED_WITH_DISCREPANCY : Status.RECEIVED);
        t.setReceivedAt(now);
        t.setMmIn(mmIn);
        t.setUpdatedAt(now);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferId", t.getId());
        payload.put("number", t.getNumber());
        payload.put("ownerCompanyId", t.getOwnerCompanyId());
        payload.put("offerId", t.getOfferId());
        payload.put("fromWarehouseId", t.getFromWarehouseId());
        payload.put("toWarehouseId", t.getToWarehouseId());
        payload.put("qty", t.getQuantity());
        payload.put("receivedQty", received);
        payload.put("shortage", t.getQuantity() - received);
        payload.put("documentNo", mmIn);
        payload.put("batches", landed);
        payload.put("receivedAt", now);
        outbox.write(AGGREGATE, t.getId(), TOPIC, "StockTransferReceived", 1, t.getOwnerCompanyId(), payload);
        return view(t, wh);
    }

    /** SCR-314.03: cancel until the goods are issued; the source reservation is released. */
    @Transactional
    public WarehouseTransfer cancel(String idOrNumber) {
        UUID company = Caller.companyId();
        StockTransfer t = transfers.lockById(find(company, idOrNumber).getId()).orElseThrow();
        requireStatus(t, StockTransfer.CANCELLABLE);
        List<StockTransferLine> ls = lines.findByTransferIdOrderBySeqAsc(t.getId());
        Map<UUID, Batch> locked = lockSources(ls);
        for (StockTransferLine l : ls) {
            Batch b = locked.get(l.getSourceBatchId());
            b.setReserved(Math.max(0, b.getReserved() - l.getQty()));
        }
        t.setStatus(Status.CANCELLED);
        t.setUpdatedAt(clock.instant());
        lowStock.check(company, java.util.Set.of(Map.entry(t.getOfferId(), t.getFromWarehouseId())));
        return view(t, support.warehousesOf(company));
    }

    // ---------------------------------------------------------------- internals

    private Batch landInto(StockTransfer t, Batch src, int qty, String mmIn, Instant now) {
        ProductLock.forReceipt(em, t.getOwnerCompanyId(), t.getOfferId());
        Batch dest = batches.findByOfferIdAndWarehouseId(t.getOfferId(), t.getToWarehouseId()).stream()
                .filter(b -> b.getBatchNo().equals(src.getBatchNo())).findFirst().orElse(null);
        if (dest == null) {
            dest = new Batch();
            dest.setId(UUID.randomUUID());
            dest.setSellerCompanyId(src.getSellerCompanyId());
            dest.setOfferId(t.getOfferId());
            dest.setWarehouseId(t.getToWarehouseId());
            dest.setBatchNo(src.getBatchNo());
            dest.setReceiptNo(mmIn);
            dest.setReceivedAt(now);
            dest.setSupplierName(src.getSupplierName());
            dest.setExpiresAt(src.getExpiresAt());
            dest.setUnitCost(src.getUnitCost());
            dest.setReceived(qty);
            dest.setOnHand(qty);
            dest.refreshStatus();
            em.persist(dest);
            // No location is set here: the insert trigger of V14 puts the new batch into the destination warehouse's
            // default location; the refresh loads it so a later flush of this entity keeps it.
            em.flush();
            em.refresh(dest);
            return dest;
        }
        dest = batches.lockByIds(List.of(dest.getId())).getFirst();
        int before = dest.getOnHand();
        // MM keeps the batch cost (T-SRC-06): same batch → same cost; a weighted average guards odd histories.
        if (before + qty > 0 && dest.getUnitCost().compareTo(src.getUnitCost()) != 0) {
            BigDecimal value = dest.getUnitCost().multiply(BigDecimal.valueOf(before))
                    .add(src.getUnitCost().multiply(BigDecimal.valueOf(qty)));
            dest.setUnitCost(value.divide(BigDecimal.valueOf(before + qty), 4, java.math.RoundingMode.HALF_UP));
        }
        dest.setOnHand(before + qty);
        dest.setReceived(dest.getReceived() + qty);
        dest.refreshStatus();
        return dest;
    }

    private Map<UUID, Batch> lockSources(List<StockTransferLine> ls) {
        List<UUID> ids = ls.stream().map(StockTransferLine::getSourceBatchId).distinct().toList();
        return ids.isEmpty() ? Map.of() : batches.lockByIds(ids).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    private UUID resolveOffer(UUID company, Warehouse from, String productName, String offerIdRaw) {
        UUID offerId = Ids.uuidOrNull(offerIdRaw);
        List<UUID> offerIds = batches.findByWarehouseIdIn(List.of(from.getId())).stream()
                .filter(b -> company.equals(b.getSellerCompanyId())).map(Batch::getOfferId).distinct().toList();
        if (offerId != null) {
            if (offerIds.contains(offerId)) {
                return offerId;
            }
            throw new ValidationException("TRANSFER_PRODUCT_UNKNOWN", "Offer has no stock in " + from.getCode());
        }
        if (productName == null || productName.isBlank()) {
            throw new ValidationException("TRANSFER_PRODUCT_UNKNOWN", "productName is required");
        }
        String wanted = productName.trim();
        // name and SKU come from the company's product card (a product may have no offer)
        @SuppressWarnings("unchecked")
        List<Object[]> cards = em.createNativeQuery("SELECT id, name, sku FROM products WHERE id IN (:ids)")
                .setParameter("ids", offerIds.isEmpty() ? List.of(new UUID(0, 0)) : offerIds).getResultList(); // never IN ()
        Set<UUID> hits = new HashSet<>();
        for (Object[] c : cards) {
            if (wanted.equalsIgnoreCase(String.valueOf(c[1]).trim()) || wanted.equalsIgnoreCase(String.valueOf(c[2]))) {
                hits.add((UUID) c[0]);
            }
        }
        return offerIds.stream()
                .filter(hits::contains)
                .findFirst()
                .orElseThrow(() -> new ValidationException("TRANSFER_PRODUCT_UNKNOWN",
                        "No stock of '" + wanted + "' in " + from.getCode()));
    }

    StockTransfer find(UUID company, String idOrNumber) {
        UUID id = Ids.uuidOrNull(idOrNumber);
        return (id != null ? transfers.findByIdAndOwnerCompanyId(id, company)
                : transfers.findByOwnerCompanyIdAndNumber(company, idOrNumber == null ? "" : idOrNumber.trim()))
                .orElseThrow(() -> new NotFoundException("Transfer not found"));
    }

    private static void requireStatus(StockTransfer t, List<Status> allowed) {
        if (!allowed.contains(t.getStatus())) {
            throw new ConflictException("TRANSFER_INVALID_TRANSITION", "Transfer is " + t.getStatus());
        }
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("TRANSFER_NEEDED_BY_REQUIRED", "neededBy is required");
        }
        try {
            return LocalDate.parse(raw.trim().length() > 10 ? raw.trim().substring(0, 10) : raw.trim());
        } catch (DateTimeParseException e) {
            throw new ValidationException("TRANSFER_NEEDED_BY_REQUIRED", "neededBy must be an ISO date");
        }
    }

    private static Instant parseInstant(String raw) {
        try {
            return java.time.OffsetDateTime.parse(raw).toInstant();
        } catch (DateTimeParseException e) {
            throw new ValidationException("TRANSFER_INVALID", "Invalid date-time " + raw);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static String iso(Instant i) {
        return i == null ? null : i.toString();
    }

    WarehouseTransfer view(StockTransfer t, Map<UUID, Warehouse> wh) {
        String from = wh.containsKey(t.getFromWarehouseId()) ? wh.get(t.getFromWarehouseId()).getCode() : "";
        String to = wh.containsKey(t.getToWarehouseId()) ? wh.get(t.getToWarehouseId()).getCode() : "";
        Vehicle vehicle = t.getVehiclePlate() == null ? null
                : new Vehicle(t.getVehiclePlate(), Objects.requireNonNullElse(t.getVehicleType(), "TRUCK"));
        return new WarehouseTransfer(t.getId().toString(), t.getNumber(), from, to, t.getProductName(),
                t.getQuantity(), t.getReceivedQuantity(), t.getDiscrepancyNote(), t.getStatus().name(),
                Dec.money(t.getPriceNet()), Dec.money(t.getUnitCostBefore()), Dec.money(t.getUnitCostAfter()),
                t.getNeededBy() == null ? null : t.getNeededBy().toString(), iso(t.getCreatedAt()), t.getCreatedBy(),
                t.getTripNo(), t.getTripNote(), t.getRunNo(), t.getDriverName(), vehicle, iso(t.getScheduledAt()),
                iso(t.getIssuedAt()), iso(t.getDepartedAt()), iso(t.getEta()), iso(t.getReceivedAt()), t.getMmOut(),
                t.getMmIn(), t.getFailReason());
    }

    private com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage;

    @org.springframework.beans.factory.annotation.Autowired
    void setPlanUsage(com.marianciuc.nexifly.inventory.plan.PlanUsage planUsage) {
        this.planUsage = planUsage;
    }
}
