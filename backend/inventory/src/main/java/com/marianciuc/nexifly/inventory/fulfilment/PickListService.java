package com.marianciuc.nexifly.inventory.fulfilment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentOrder.Status;
import com.marianciuc.nexifly.inventory.product.ProductReads;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.transfer.StockSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pick lists (vault note 34 §9 {@code GET /inventory/pick-lists?orderId=|date=&warehouseId=}, flow 48 step 7):
 * reservation lines of the paid orders with batch (FEFO/FIFO allocation), storage location (zone), expiry and
 * quantity still to pick, sorted along the walking path (location, then expiry). Built from the picking queue
 * ({@link FulfilmentService#sync}: one row per paid order × seller, one line per reservation line).
 */
@Service
public class PickListService {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PickListLine(String lineId, String offerId, String productName, String unit, String batchId,
                               String batchNo, String location, String expiresAt, int quantity, int picked,
                               int remaining, boolean fefo, String status, double weightKgPerUnit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PickList(String orderId, String orderNumber, String buyerName, String warehouseCode,
                           String status, String deliveryStart, String cutoffAt, int totalQuantity,
                           int remainingQuantity, double weightKg, List<PickListLine> lines) {
    }

    private final FulfilmentService fulfilment;
    private final FulfilmentOrderRepository orders;
    private final FulfilmentLineRepository lines;
    private final BatchRepository batches;
    private final StockSupport support;
    private final ProductReads productReads;

    public PickListService(FulfilmentService fulfilment, FulfilmentOrderRepository orders,
                           FulfilmentLineRepository lines, BatchRepository batches, StockSupport support,
                           ProductReads productReads) {
        this.productReads = productReads;
        this.fulfilment = fulfilment;
        this.orders = orders;
        this.lines = lines;
        this.batches = batches;
        this.support = support;
    }

    /** Filters: {@code orderId} (UUID or order number), {@code date} (delivery day, Europe/Warsaw), warehouse id or code. */
    @Transactional
    public List<PickList> list(String orderId, String date, String warehouse) {
        UUID company = Caller.companyId();
        fulfilment.sync(company);
        Map<UUID, Warehouse> wh = support.warehousesOf(company);
        UUID warehouseId = null;
        if (warehouse != null && !warehouse.isBlank()) {
            UUID id = Ids.uuidOrNull(warehouse.trim());
            warehouseId = (id != null ? Optional.ofNullable(wh.get(id)) : support.warehouseByCode(company, warehouse.trim()))
                    .map(Warehouse::getId).orElseThrow(() -> new NotFoundException("Warehouse not found"));
        }
        LocalDate day = day(date);
        UUID onlyWh = warehouseId;
        List<FulfilmentOrder> rows = orders.findBySellerCompanyIdAndStatusNot(company, Status.CANCELLED).stream()
                .filter(o -> orderId == null || orderId.isBlank() || matches(o, orderId.trim()))
                .filter(o -> onlyWh == null || onlyWh.equals(o.getWarehouseId()))
                .filter(o -> day == null || day.equals(localDay(o)))
                .sorted(Comparator.comparing(FulfilmentOrder::getCutoffAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(FulfilmentOrder::getOrderNumber, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return views(rows, wh);
    }

    /** {@code GET /inventory/pick-lists/{orderId}}: one order of the caller's company, else 404. */
    @Transactional
    public PickList get(String orderId) {
        List<PickList> found = list(orderId, null, null);
        if (found.isEmpty()) {
            throw new NotFoundException("Pick list not found");
        }
        return found.getFirst();
    }

    private List<PickList> views(List<FulfilmentOrder> rows, Map<UUID, Warehouse> wh) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<FulfilmentLine>> byOrder = lines.findByFulfilmentOrderIdIn(rows.stream().map(FulfilmentOrder::getId)
                .toList()).stream().collect(Collectors.groupingBy(FulfilmentLine::getFulfilmentOrderId));
        List<UUID> offerIds = byOrder.values().stream().flatMap(List::stream).map(FulfilmentLine::getOfferId)
                .distinct().toList();
        Map<UUID, BigDecimal> unitWeights = productReads.unitWeights(offerIds);
        Map<UUID, String> unitLabels = productReads.unitLabels(offerIds);
        Map<UUID, String> names = productReads.names(offerIds);
        Map<UUID, Batch> allBatches = batches.findAllById(byOrder.values().stream().flatMap(List::stream)
                .map(FulfilmentLine::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<PickList> out = new ArrayList<>();
        for (FulfilmentOrder o : rows) {
            List<PickListLine> pls = new ArrayList<>();
            BigDecimal weight = BigDecimal.ZERO;
            for (FulfilmentLine l : byOrder.getOrDefault(o.getId(), List.of())) {
                Batch b = allBatches.get(l.getBatchId());
                BigDecimal unitWeight = unitWeights.getOrDefault(l.getOfferId(), BigDecimal.ZERO);
                weight = weight.add(unitWeight.multiply(BigDecimal.valueOf(l.getQuantity())));
                pls.add(new PickListLine(l.getId().toString(), l.getOfferId().toString(),
                        names.getOrDefault(l.getOfferId(), ""), unitLabels.getOrDefault(l.getOfferId(), "szt."),
                        b == null ? null : b.getId().toString(), b == null ? "" : b.getBatchNo(),
                        b == null ? "" : b.getLocation(),
                        b == null || b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), l.getQuantity(),
                        l.getPicked(), Math.max(0, l.getQuantity() - l.getPicked()), l.isFefo(), l.status(),
                        unitWeight.doubleValue()));
            }
            pls.sort(Comparator.comparing(PickListLine::location, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(PickListLine::expiresAt, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(PickListLine::productName));
            Warehouse w = wh.get(o.getWarehouseId());
            out.add(new PickList(o.getOrderId().toString(), o.getOrderNumber(), o.getBuyerName(),
                    w == null ? "" : w.getCode(), o.getStatus().name(), iso(o.getDeliveryStart()), iso(o.getCutoffAt()),
                    pls.stream().mapToInt(PickListLine::quantity).sum(),
                    pls.stream().mapToInt(PickListLine::remaining).sum(),
                    weight.setScale(1, RoundingMode.HALF_UP).doubleValue(), pls));
        }
        return out;
    }

    private static boolean matches(FulfilmentOrder o, String ref) {
        UUID id = Ids.uuidOrNull(ref);
        return id != null ? id.equals(o.getOrderId()) || id.equals(o.getId()) : ref.equals(o.getOrderNumber());
    }

    static LocalDate day(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Invalid 'date': expected YYYY-MM-DD");
        }
    }

    private static LocalDate localDay(FulfilmentOrder o) {
        Instant at = o.getDeliveryStart() != null ? o.getDeliveryStart()
                : o.getCutoffAt() != null ? o.getCutoffAt() : o.getCreatedAt();
        return at == null ? null : at.atZone(NexlifyTime.ZONE).toLocalDate();
    }

    private static String iso(Instant i) {
        return i == null ? null : i.toString();
    }
}
