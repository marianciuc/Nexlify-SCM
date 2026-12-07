package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocLineInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocumentView;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService.TradeLink;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService.Kind;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/**
 * "Przyjmij": creates the DRAFT PZ of what a sent purchase order still has to receive. The warehouse worker then types
 * batches, expiry and the real quantity and posts it as any PZ.
 *
 * <p><b>Lock order.</b> This method takes only the order row {@code FOR UPDATE} (a second receive, cancel and close
 * queue behind it). The document post path locks {@code document -> batches -> order} (see
 * {@link PurchaseDocumentListener}); nothing is locked here that the post path holds before the order, so no cycle.
 */
@Service
public class PurchaseReceiveService {

    public static final String PURCHASE_ORDER_NOTHING_TO_RECEIVE = "PURCHASE_ORDER_NOTHING_TO_RECEIVE";

    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository lineRepository;
    private final PurchaseOrderService orderService;
    private final CounterpartyService counterparties;
    private final WarehouseRepository warehouses;
    private final StockDocumentService documents;
    private final Clock clock;

    public PurchaseReceiveService(PurchaseOrderRepository orders, PurchaseOrderLineRepository lineRepository,
                                  PurchaseOrderService orderService, CounterpartyService counterparties,
                                  WarehouseRepository warehouses, StockDocumentService documents, Clock clock) {
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.orderService = orderService;
        this.counterparties = counterparties;
        this.warehouses = warehouses;
        this.documents = documents;
        this.clock = clock;
    }

    /** Creates the PZ draft of the order; returns its id. */
    @Transactional
    public UUID receive(UUID orderId) {
        UUID company = Caller.companyId();
        PurchaseOrder order = orders.lockByIdAndCompanyId(orderId, company).orElseThrow(
                () -> new NotFoundException(PurchaseOrderService.PURCHASE_ORDER_NOT_FOUND, "Purchase order not found"));
        if (PurchaseOrder.RECEIVED.equals(order.getStatus())) {
            throw new ConflictException(PURCHASE_ORDER_NOTHING_TO_RECEIVE, "The order is already received in full");
        }
        if (!PurchaseOrder.SENT.equals(order.getStatus()) && !PurchaseOrder.PARTIALLY_RECEIVED.equals(order.getStatus())) {
            throw new ConflictException(PurchaseOrderService.PURCHASE_ORDER_INVALID_TRANSITION,
                    "Cannot receive an order in status " + order.getStatus());
        }
        orderService.requireNoDraftDocument(order);
        // the document side does not validate TradeLink.counterpartyId
        counterparties.requireActive(company, order.getCounterpartyId(), Kind.SUPPLIER);
        Warehouse warehouse = warehouses.findById(order.getWarehouseId())
                .filter(w -> company.equals(w.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));

        List<StockDocLineInput> out = new ArrayList<>();
        for (PurchaseOrderLine l : lineRepository.findByOrderIdOrderByLineNo(order.getId())) {
            int remainder = l.getBaseQuantity() - l.getReceivedBase();
            if (remainder > 0) {
                out.add(proposal(l, remainder, out.size() + 1));
            }
        }
        if (out.isEmpty()) {
            throw new ConflictException(PURCHASE_ORDER_NOTHING_TO_RECEIVE, "Nothing of the order is left to receive");
        }
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        StockDocInput in = new StockDocInput(null, "PZ", warehouse.getCode(), null, order.getCpName(),
                order.getSupplierRef(), today.toString(), null, null, null, out, List.of(), null, null, null);
        StockDocumentView draft = documents.saveDraftLinked(in,
                new TradeLink(order.getCounterpartyId(), null, order.getId(), order.getNumber()));
        return UUID.fromString(draft.id());
    }

    /**
     * The proposed line: the remainder in the unit of the order line when it divides evenly by the unit factor
     * ({@code base_quantity / quantity}), otherwise in base units (unit blank) with the price per base unit.
     * The batch number is left blank: the warehouse worker types it.
     */
    private static StockDocLineInput proposal(PurchaseOrderLine l, int remainder, int no) {
        int factor = l.getQuantity() > 0 ? Math.max(1, l.getBaseQuantity() / l.getQuantity()) : 1;
        String unit = factor > 1 && remainder % factor == 0 ? l.getUnitCode() : "";
        int quantity = factor > 1 && remainder % factor == 0 ? remainder / factor : remainder;
        BigDecimal price = l.getNetPrice() == null ? BigDecimal.ZERO
                : factor > 1 && remainder % factor != 0
                ? l.getNetPrice().divide(BigDecimal.valueOf(factor), 4, RoundingMode.HALF_EVEN) : l.getNetPrice();
        return new StockDocLineInput("l" + no, l.getProductId().toString(), "", null, null, unit, "", null, quantity,
                price.toPlainString(), null, null, l.getId().toString());
    }
}
