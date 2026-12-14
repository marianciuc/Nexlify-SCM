package com.marianciuc.nexifly.inventory.trade.sales;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.saga.Allocator;
import com.marianciuc.nexifly.inventory.stock.Batch;
import com.marianciuc.nexifly.inventory.stock.BatchRepository;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;

/**
 * "Wydaj": creates the DRAFT WZ of what a confirmed sales order still has to issue and the warehouse has on hand.
 * Batches are chosen by the product's policy (FEFO / FIFO / LIFO) through {@link Allocator}. Nothing is reserved and
 * nothing is written to {@code batches}: posting the WZ re-validates stock, so a stale read here is harmless.
 *
 * <p><b>Lock order.</b> This method takes the order row {@code FOR UPDATE} first (so cancel and a second issue queue
 * behind it) and then reads the batches WITHOUT a row lock. The document post path locks {@code document -> batches ->
 * order} (see {@link SalesDocumentListener}); a batch lock here would close the cycle order -> batch / batch -> order,
 * so none is taken.
 */
@Service
public class SalesIssueService {

    public static final String SALES_ORDER_NOTHING_TO_ISSUE = "SALES_ORDER_NOTHING_TO_ISSUE";

    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lineRepository;
    private final CounterpartyService counterparties;
    private final ProductService products;
    private final BatchRepository batches;
    private final WarehouseRepository warehouses;
    private final StockDocumentService documents;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public SalesIssueService(SalesOrderRepository orders, SalesOrderLineRepository lineRepository,
                             CounterpartyService counterparties, ProductService products, BatchRepository batches,
                             WarehouseRepository warehouses, StockDocumentService documents,
                             NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.counterparties = counterparties;
        this.products = products;
        this.batches = batches;
        this.warehouses = warehouses;
        this.documents = documents;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Creates the WZ draft of the order; returns its id. */
    @Transactional
    public UUID issue(UUID orderId) {
        UUID company = Caller.companyId();
        SalesOrder order = orders.lockByIdAndCompanyId(orderId, company)
                .orElseThrow(() -> new NotFoundException(SalesOrderService.SALES_ORDER_NOT_FOUND, "Sales order not found"));
        if (!SalesOrder.CONFIRMED.equals(order.getStatus()) && !SalesOrder.PARTIALLY_ISSUED.equals(order.getStatus())) {
            throw new ConflictException(SalesOrderService.SALES_ORDER_INVALID_TRANSITION,
                    "Cannot issue an order in status " + order.getStatus());
        }
        Boolean open = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM stock_documents WHERE owner_company_id = :company AND sales_order_id = :id
                                                    AND status = 'DRAFT')
                """, new MapSqlParameterSource("id", order.getId()).addValue("company", company), Boolean.class);
        if (Boolean.TRUE.equals(open)) {
            throw new ConflictException(SalesOrderService.SALES_ORDER_OPEN_DOCUMENT,
                    "The order already has a draft issue document");
        }
        counterparties.requireActive(company, order.getCounterpartyId(), Kind.CUSTOMER);
        Warehouse warehouse = warehouses.findById(order.getWarehouseId())
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));

        List<SalesOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        Map<UUID, List<SalesOrderLine>> byProduct = lines.stream()
                .filter(l -> l.getBaseQuantity() > l.getIssuedBase())
                .collect(Collectors.groupingBy(SalesOrderLine::getProductId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, Product> cards = products.findAll(company, byProduct.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));

        List<StockDocLineInput> out = new ArrayList<>();
        for (Map.Entry<UUID, List<SalesOrderLine>> e : byProduct.entrySet()) {
            Product card = cards.get(e.getKey());
            if (card == null) {
                continue;
            }
            long remaining = e.getValue().stream().mapToLong(l -> l.getBaseQuantity() - l.getIssuedBase()).sum();
            List<Batch> eligible = batches.findByOfferIdAndWarehouseId(e.getKey(), warehouse.getId()).stream()
                    .filter(b -> b.available() > 0 && b.getRecalledAt() == null
                            && (b.getExpiresAt() == null || b.getExpiresAt().isAfter(today)))
                    .toList();
            long available = eligible.stream().mapToLong(Batch::available).sum();
            int demand = (int) Math.min(remaining, available);
            if (demand <= 0) {
                continue;
            }
            // minShelfDays is 0 on purpose: a direct sale is the owner's own decision; the product's minimum shelf
            // life protects marketplace buyers. "Not expired" is expires_at > today, as in Availability.
            Allocator.Result result = Allocator.allocate(
                    List.of(new Allocator.Demand(e.getKey(), demand, card.getBatchPolicy(), 0)), eligible,
                    List.of(warehouse.getId()), today);
            splitOverLines(e.getValue(), result.picks(), out);
        }
        if (out.isEmpty()) {
            throw new ConflictException(SALES_ORDER_NOTHING_TO_ISSUE, "Nothing of the order is on hand to issue");
        }
        StockDocInput in = new StockDocInput(null, "WZ", warehouse.getCode(), null, null, null,
                today.toString(), null, null, null, out, List.of(), null, null, null);
        StockDocumentView draft = documents.saveDraftLinked(in,
                new TradeLink(order.getCounterpartyId(), order.getId(), null, order.getNumber()));
        return UUID.fromString(draft.id());
    }

    /** Splits the picks of one product over its order lines in line order, each up to its remainder. */
    private static void splitOverLines(List<SalesOrderLine> lines, List<Allocator.Pick> picks,
                                       List<StockDocLineInput> out) {
        int[] room = lines.stream().mapToInt(l -> l.getBaseQuantity() - l.getIssuedBase()).toArray();
        for (Allocator.Pick pick : picks) {
            int left = pick.qty();
            for (int i = 0; i < room.length && left > 0; i++) {
                int take = Math.min(left, room[i]);
                if (take <= 0) {
                    continue;
                }
                room[i] -= take;
                left -= take;
                Batch b = pick.batch();
                out.add(new StockDocLineInput("l" + (out.size() + 1), pick.offerId().toString(), "", null, null, null,
                        b.getBatchNo(), b.getExpiresAt() == null ? null : b.getExpiresAt().toString(), take, "0", null,
                        null, lines.get(i).getId().toString()));
            }
        }
    }
}
