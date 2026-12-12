package com.marianciuc.nexifly.inventory.trade.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.common.DocumentNumbering;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import com.marianciuc.nexifly.inventory.partner.Counterparty;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService.Kind;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.product.UnitService;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import com.marianciuc.nexifly.inventory.trade.TradeEvents;
import com.marianciuc.nexifly.inventory.trade.price.PriceRules;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolveLineInput;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceDtos.ResolvedLine;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceService;
import com.marianciuc.nexifly.inventory.trade.sales.Availability.Level;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.DeliveryInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.DocRef;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.LineInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.LineView;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderInput;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderSummary;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderDtos.SalesOrderView;

/**
 * Direct sales orders (ZS). A draft is priced on every save (price list tier or base price, or the manual price of the
 * line); confirming numbers it and snapshots the counterparty. Orders never reserve stock: availability is shown only.
 */
@Service
public class SalesOrderService {

    public static final String SALES_ORDER_NOT_FOUND = "SALES_ORDER_NOT_FOUND";
    public static final String SALES_ORDER_NOT_EDITABLE = "SALES_ORDER_NOT_EDITABLE";
    public static final String SALES_ORDER_INVALID_TRANSITION = "SALES_ORDER_INVALID_TRANSITION";
    public static final String SALES_ORDER_LINE_PRICE_MISSING = "SALES_ORDER_LINE_PRICE_MISSING";
    public static final String SALES_ORDER_EMPTY = "SALES_ORDER_EMPTY";
    public static final String SALES_ORDER_OPEN_DOCUMENT = "SALES_ORDER_OPEN_DOCUMENT";
    public static final String SALES_ORDER_PRODUCT_ARCHIVED = "SALES_ORDER_PRODUCT_ARCHIVED";
    /** 409: the order has live advances (WS-4 §5.9); correct the ZAL to zero or cancel it, refund in settlements. */
    public static final String SALES_ORDER_HAS_ADVANCES = "SALES_ORDER_HAS_ADVANCES";
    /** 409: the delivery is on the road or done (WS-6 §5.11); cancel or switch to pickup only through a return. */
    public static final String SALES_ORDER_DELIVERY_LOCKED = "SALES_ORDER_DELIVERY_LOCKED";

    private static final int MAX_TERM_DAYS = 3650;
    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);
    private static final Set<String> STATUSES = Set.of(SalesOrder.DRAFT, SalesOrder.CONFIRMED,
            SalesOrder.PARTIALLY_ISSUED, SalesOrder.ISSUED, SalesOrder.CANCELLED, SalesOrder.CLOSED);
    private static final Set<String> OPEN = Set.of(SalesOrder.DRAFT, SalesOrder.CONFIRMED, SalesOrder.PARTIALLY_ISSUED);

    private final SalesOrderRepository orders;
    private final SalesOrderLineRepository lineRepository;
    private final CounterpartyService counterparties;
    private final ProductService products;
    private final UnitService units;
    private final TradePriceService prices;
    private final WarehouseRepository warehouses;
    private final DocumentNumbering numbering;
    private final Availability availability;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final TradeEvents events;
    private final EntitlementsProjection entitlements;

    public SalesOrderService(SalesOrderRepository orders, SalesOrderLineRepository lineRepository,
                             CounterpartyService counterparties, ProductService products, UnitService units,
                             TradePriceService prices, WarehouseRepository warehouses, DocumentNumbering numbering,
                             Availability availability, NamedParameterJdbcTemplate jdbc, Clock clock,
                             TradeEvents events, EntitlementsProjection entitlements) {
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.counterparties = counterparties;
        this.products = products;
        this.units = units;
        this.prices = prices;
        this.warehouses = warehouses;
        this.numbering = numbering;
        this.availability = availability;
        this.jdbc = jdbc;
        this.clock = clock;
        this.events = events;
        this.entitlements = entitlements;
    }

    // ------------------------------------------------------------------------------------------------ commands

    @Transactional
    public SalesOrderView create(SalesOrderInput in) {
        UUID company = Caller.companyId();
        SalesOrder order = new SalesOrder();
        order.setId(UUID.randomUUID());
        order.setCompanyId(company);
        order.setStatus(SalesOrder.DRAFT);
        order.setCreatedAt(clock.instant());
        order.setCreatedBy(Caller.actor());
        List<SalesOrderLine> lines = fill(order, in);
        orders.saveAndFlush(order);
        lineRepository.saveAll(lines);
        return view(order, lines);
    }

    @Transactional
    public SalesOrderView update(UUID id, SalesOrderInput in) {
        SalesOrder order = lock(id);
        if (!SalesOrder.DRAFT.equals(order.getStatus())) {
            throw new ConflictException(SALES_ORDER_NOT_EDITABLE, "Only a draft order can be edited");
        }
        List<SalesOrderLine> lines = fill(order, in);
        lineRepository.deleteByOrderId(order.getId());
        lineRepository.flush();
        orders.saveAndFlush(order);
        lineRepository.saveAll(lines);
        return view(order, lines);
    }

    @Transactional
    public SalesOrderView confirm(UUID id) {
        SalesOrder order = lock(id);
        requireStatus(order, "confirm", SalesOrder.DRAFT);
        List<SalesOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        if (lines.isEmpty()) {
            throw new ValidationException(SALES_ORDER_EMPTY, "The order has no lines");
        }
        Counterparty cp = counterparties.requireActive(order.getCompanyId(), order.getCounterpartyId(), Kind.CUSTOMER);
        Map<UUID, Product> current = products.findAll(order.getCompanyId(),
                lines.stream().map(SalesOrderLine::getProductId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        for (SalesOrderLine line : lines) {
            Product product = current.get(line.getProductId());
            if (product != null && Product.ARCHIVED.equals(product.getStatus())) {
                throw new ValidationException(SALES_ORDER_PRODUCT_ARCHIVED,
                        "Product " + product.getSku() + " is archived");
            }
            if (line.getNetPrice() == null) {
                throw new ValidationException(SALES_ORDER_LINE_PRICE_MISSING, "Line " + line.getLineNo() + " has no price",
                        List.of(new FieldViolation("lines[" + (line.getLineNo() - 1) + "].netPrice",
                                SALES_ORDER_LINE_PRICE_MISSING, "A price is required to confirm the order")));
            }
        }
        SalesOrderDelivery delivery = order.getDelivery();
        if (delivery.ownFleet()) {
            entitlements.forCompany(order.getCompanyId()).requireModule(PlanModule.TRANSPORT);
            delivery.requireAddress();
        }
        order.setNumber(numbering.next(order.getCompanyId(), "ZS"));
        order.setCpName(cp.getName());
        order.setCpNip(cp.getNip());
        order.setCpAddress(address(cp));
        order.setStatus(SalesOrder.CONFIRMED);
        order.setConfirmedAt(clock.instant());
        touch(order);
        if (delivery.ownFleet()) {
            delivery.setStatus(SalesOrderDelivery.REQUESTED);
            events.directDeliveryRequested(order, lines);
        }
        orders.saveAndFlush(order);
        return view(order, lines);
    }

    /**
     * Changes how the order is delivered. A draft takes any delivery (no event yet). After confirming, the only change
     * is a switch to PICKUP (withdraws a delivery that is still with the planner: {@code DirectDeliveryCancelled}) or,
     * from PICKUP, to OWN_FLEET (asks for it now: {@code DirectDeliveryRequested}, and {@code Ready} if the order is
     * already fully issued). A delivery on the road or delivered is 409 {@code SALES_ORDER_DELIVERY_LOCKED}.
     */
    @Transactional
    public SalesOrderView changeDelivery(UUID id, DeliveryInput in) {
        SalesOrder order = lock(id);
        SalesOrderDelivery delivery = order.getDelivery();
        List<SalesOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        if (SalesOrder.DRAFT.equals(order.getStatus())) {
            applyDraftDelivery(order, in);
        } else {
            requireStatus(order, "change the delivery of", SalesOrder.CONFIRMED, SalesOrder.PARTIALLY_ISSUED,
                    SalesOrder.ISSUED);
            if (delivery.ownFleet()) {
                requireNotLocked(order);
                SalesOrderDelivery wanted = new SalesOrderDelivery();
                wanted.apply(in);
                if (wanted.ownFleet()) {
                    throw new ConflictException(SALES_ORDER_NOT_EDITABLE, "The delivery of a confirmed order can only be "
                            + "switched to pickup");
                }
                withdraw(order, "MODE_CHANGED");
                delivery.apply(in);
            } else {
                delivery.apply(in);
                if (delivery.ownFleet()) {
                    entitlements.forCompany(order.getCompanyId()).requireModule(PlanModule.TRANSPORT);
                    delivery.requireAddress();
                    delivery.setStatus(SalesOrderDelivery.REQUESTED);
                    events.directDeliveryRequested(order, lines);
                    if (SalesOrder.ISSUED.equals(order.getStatus())) {
                        delivery.setStatus(SalesOrderDelivery.READY);
                        events.directDeliveryReady(order);
                    }
                }
            }
        }
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lines);
    }

    private void applyDraftDelivery(SalesOrder order, DeliveryInput in) {
        SalesOrderDelivery delivery = order.getDelivery();
        delivery.apply(in);
        if (delivery.ownFleet()) {
            entitlements.forCompany(order.getCompanyId()).requireModule(PlanModule.TRANSPORT);
        }
    }

    private static void requireNotLocked(SalesOrder order) {
        if (order.getDelivery().ownFleet() && SalesOrderDelivery.LOCKED.contains(order.getDelivery().getStatus())) {
            throw new ConflictException(SALES_ORDER_DELIVERY_LOCKED,
                    "The delivery is already on the road or delivered; use a return instead");
        }
    }

    /** Withdraws a delivery still with the planner: status CANCELLED and {@code DirectDeliveryCancelled}. */
    private void withdraw(SalesOrder order, String reason) {
        SalesOrderDelivery delivery = order.getDelivery();
        if (delivery.ownFleet() && SalesOrderDelivery.WITHDRAWABLE.contains(delivery.getStatus())) {
            delivery.setStatus(SalesOrderDelivery.CANCELLED);
            events.directDeliveryCancelled(order, reason);
        }
    }

    @Transactional
    public SalesOrderView cancel(UUID id) {
        SalesOrder order = lock(id);
        requireStatus(order, "cancel", SalesOrder.DRAFT, SalesOrder.CONFIRMED);
        requireNotLocked(order);
        requireNoDraftDocument(order, "cancel");
        if (order.getAdvanceGross() != null && order.getAdvanceGross().signum() > 0) {
            throw new ConflictException(SALES_ORDER_HAS_ADVANCES,
                    "Skoryguj fakturę zaliczkową do zera lub ją anuluj; zwrot wpłaty — w rozrachunkach");
        }
        order.setStatus(SalesOrder.CANCELLED);
        withdraw(order, "ORDER_CANCELLED");
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lineRepository.findByOrderIdOrderByLineNo(order.getId()));
    }

    @Transactional
    public SalesOrderView close(UUID id) {
        SalesOrder order = lock(id);
        requireStatus(order, "close", SalesOrder.PARTIALLY_ISSUED);
        requireNoDraftDocument(order, "close");
        order.setStatus(SalesOrder.CLOSED);
        order.setClosedAt(clock.instant());
        // the target of "invoiced" is now what was issued, not what was ordered
        List<SalesOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        SalesOrderInvoicing.recompute(order, lines);
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lines);
    }

    private void requireNoDraftDocument(SalesOrder order, String verb) {
        Boolean open = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM stock_documents WHERE owner_company_id = :company AND sales_order_id = :id
                                                    AND status = 'DRAFT')
                """, new MapSqlParameterSource("id", order.getId()).addValue("company", order.getCompanyId()),
                Boolean.class);
        if (Boolean.TRUE.equals(open)) {
            throw new ConflictException(SALES_ORDER_OPEN_DOCUMENT, "The order has a draft issue document; delete it first");
        }
    }

    // ------------------------------------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public SalesOrderView get(UUID id) {
        SalesOrder order = requireOwn(Caller.companyId(), id);
        return view(order, lineRepository.findByOrderIdOrderByLineNo(order.getId()));
    }

    /** The company's order with this id; another company's id is 404 as well. */
    @Transactional(readOnly = true)
    public SalesOrder requireOwn(UUID companyId, UUID id) {
        return orders.findByIdAndCompanyId(id, companyId).orElseThrow(SalesOrderService::notFound);
    }

    @Transactional(readOnly = true)
    public Page<SalesOrderSummary> list(String status, UUID counterpartyId, LocalDate from, LocalDate to,
                                        Pageable pageable) {
        return list(status, counterpartyId, from, to, null, pageable);
    }

    /** {@code deliveryStatus}: a comma list of delivery statuses ("Do dostawy" = READY,PLANNED); blank = any. */
    @Transactional(readOnly = true)
    public Page<SalesOrderSummary> list(String status, UUID counterpartyId, LocalDate from, LocalDate to,
                                        String deliveryStatus, Pageable pageable) {
        String wanted = status == null || status.isBlank() ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!wanted.isEmpty() && !STATUSES.contains(wanted)) {
            throw new BadRequestException("Unknown status " + status);
        }
        for (LocalDate d : new LocalDate[] {from, to}) {
            if (d != null && (d.isBefore(MIN_DATE) || d.isAfter(MAX_DATE))) {
                throw new BadRequestException("from and to must be between 2000-01-01 and 2100-12-31");
            }
        }
        List<String> deliveryStatuses = deliveryStatuses(deliveryStatus);
        MapSqlParameterSource p = new MapSqlParameterSource("company", Caller.companyId()).addValue("status", wanted)
                .addValue("cp", counterpartyId).addValue("from", from).addValue("to", to)
                .addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        String where = """
                WHERE o.company_id = :company AND (:status = '' OR o.status = :status)
                  AND (CAST(:cp AS uuid) IS NULL OR o.counterparty_id = CAST(:cp AS uuid))
                  AND (CAST(:from AS date) IS NULL OR o.order_date >= CAST(:from AS date))
                  AND (CAST(:to AS date) IS NULL OR o.order_date <= CAST(:to AS date))
                """ + (deliveryStatuses.isEmpty() ? "" : " AND o.delivery_status IN (:deliveryStatuses)");
        if (!deliveryStatuses.isEmpty()) {
            p.addValue("deliveryStatuses", deliveryStatuses);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sales_orders o " + where, p, Long.class);
        List<SalesOrderSummary> rows = jdbc.query("""
                SELECT o.id, o.number, o.status, o.counterparty_id, COALESCE(o.cp_name, c.name) AS cp_name,
                       o.warehouse_id, o.order_date, o.due_date, o.total_net, o.total_gross, o.invoice_status,
                       (SELECT COUNT(*) FROM sales_order_lines l WHERE l.order_id = o.id) AS line_count,
                       o.delivery_mode, o.delivery_status
                FROM sales_orders o JOIN counterparties c ON c.id = o.counterparty_id
                """ + where + " ORDER BY o.order_date DESC, o.created_at DESC, o.id LIMIT :limit OFFSET :offset", p,
                (rs, i) -> new SalesOrderSummary(rs.getString("id"), rs.getString("number"), rs.getString("status"),
                        rs.getString("counterparty_id"), rs.getString("cp_name"), rs.getString("warehouse_id"),
                        rs.getObject("order_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                        rs.getBigDecimal("total_net"), rs.getBigDecimal("total_gross"), rs.getString("invoice_status"),
                        rs.getInt("line_count"), rs.getString("delivery_mode"), rs.getString("delivery_status")));
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    private static List<String> deliveryStatuses(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String s = part.trim().toUpperCase(Locale.ROOT);
            if (s.isEmpty()) {
                continue;
            }
            if (!SalesOrderDelivery.STATUSES.contains(s)) {
                throw new BadRequestException("Unknown deliveryStatus " + part.trim());
            }
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------ status function

    /**
     * Status of an issued order from its lines (used by the issue documents): CLOSED and CANCELLED (and a DRAFT) stay;
     * nothing issued is CONFIRMED, every line issued is ISSUED, anything between is PARTIALLY_ISSUED.
     */
    static void recompute(SalesOrder order, List<SalesOrderLine> lines) {
        if (!OPEN.contains(order.getStatus()) && !SalesOrder.ISSUED.equals(order.getStatus())
                || SalesOrder.DRAFT.equals(order.getStatus())) {
            return;
        }
        long issued = lines.stream().mapToLong(SalesOrderLine::getIssuedBase).sum();
        if (issued == 0) {
            order.setStatus(SalesOrder.CONFIRMED);
        } else if (lines.stream().allMatch(l -> l.getIssuedBase() >= l.getBaseQuantity())) {
            order.setStatus(SalesOrder.ISSUED);
        } else {
            order.setStatus(SalesOrder.PARTIALLY_ISSUED);
        }
    }

    // ------------------------------------------------------------------------------------------------ building

    /** Validates the input and fills {@code order} and its new lines; nothing is saved here. */
    private List<SalesOrderLine> fill(SalesOrder order, SalesOrderInput in) {
        if (in == null) {
            throw new BadRequestException("Request body is required");
        }
        UUID company = order.getCompanyId();
        if (in.counterpartyId() == null) {
            throw new BadRequestException("counterpartyId is required");
        }
        if (in.warehouseId() == null) {
            throw new BadRequestException("warehouseId is required");
        }
        Counterparty cp = counterparties.requireActive(company, in.counterpartyId(), Kind.CUSTOMER);
        warehouses.findById(in.warehouseId()).filter(w -> company.equals(w.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));
        LocalDate orderDate = in.orderDate() != null ? bounded(in.orderDate(), "orderDate")
                : LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        if (in.dueDate() != null) {
            bounded(in.dueDate(), "dueDate");
        }
        int term = in.paymentTermDays() != null ? in.paymentTermDays() : cp.getPaymentTermDays();
        if (term < 0 || term > MAX_TERM_DAYS) {
            throw new BadRequestException("paymentTermDays must be between 0 and " + MAX_TERM_DAYS);
        }
        if (in.dueDate() != null && in.dueDate().isBefore(orderDate)) {
            throw new ValidationException("PRICE_PERIOD_INVALID", "dueDate is before orderDate",
                    List.of(new FieldViolation("dueDate", "PRICE_PERIOD_INVALID", "dueDate must not be before orderDate")));
        }
        order.setCounterpartyId(cp.getId());
        order.setWarehouseId(in.warehouseId());
        order.setOrderDate(orderDate);
        order.setPaymentTermDays(term);
        order.setDueDate(in.dueDate()); // the expected issue date: null when not given
        order.setCustomerRef(text(in.customerRef(), 64, "customerRef"));
        order.setNote(text(in.note(), 2000, "note"));
        applyDraftDelivery(order, in.delivery());
        touch(order);

        List<SalesOrderLine> lines = lines(order, in, cp);
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal vat = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (SalesOrderLine line : lines) {
            if (line.getLineNet() != null) {
                net = SalesOrderTotals.fits(net.add(line.getLineNet()));
                vat = SalesOrderTotals.fits(vat.add(line.getLineVat()));
                gross = SalesOrderTotals.fits(gross.add(line.getLineGross()));
            }
        }
        order.setTotalNet(net);
        order.setTotalVat(vat);
        order.setTotalGross(gross);
        return lines;
    }

    private List<SalesOrderLine> lines(SalesOrder order, SalesOrderInput in, Counterparty cp) {
        List<LineInput> input = in.lines() == null ? List.of() : in.lines();
        PriceRules.sizeOk(input.size());
        for (LineInput line : input) {
            if (line == null) {
                throw new BadRequestException("lines must not contain null");
            }
            PriceRules.productId(line.productId());
            if (line.quantity() == null || line.quantity() <= 0) {
                throw new ValidationException(TradePriceService.PRICE_QUANTITY_INVALID, "quantity must be greater than 0",
                        List.of(new FieldViolation("quantity", TradePriceService.PRICE_QUANTITY_INVALID,
                                "quantity must be greater than 0")));
            }
        }
        Set<UUID> ids = input.stream().map(LineInput::productId).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<UUID, Product> found = PriceRules.products(products, order.getCompanyId(), ids);
        for (Product p : found.values()) {
            if (Product.ARCHIVED.equals(p.getStatus())) {
                throw new ValidationException(SALES_ORDER_PRODUCT_ARCHIVED, "Product " + p.getSku() + " is archived");
            }
        }
        // the lines without a manual price are priced in one call
        List<ResolveLineInput> toPrice = input.stream().filter(l -> l.netPrice() == null)
                .map(l -> new ResolveLineInput(l.productId(), l.unit(), l.quantity())).toList();
        List<ResolvedLine> resolved = toPrice.isEmpty() ? List.of()
                : prices.resolve(cp.getId(), order.getOrderDate(), toPrice);
        Map<UUID, String> labels = new HashMap<>();
        Map<String, UnitService.Converted> factors = new HashMap<>(); // one conversion per distinct (product, unit)
        List<SalesOrderLine> out = new ArrayList<>(input.size());
        int priced = 0;
        for (int i = 0; i < input.size(); i++) {
            LineInput in1 = input.get(i);
            Product product = found.get(in1.productId());
            UnitService.Converted c = factors.computeIfAbsent(product.getId() + "/" + in1.unit(),
                    k -> units.toBase(product.getId(), product.getBaseUnit(),
                            labels.computeIfAbsent(product.getId(), id -> products.unitLabel(product.getBaseUnit())),
                            in1.unit(), 1, null));
            SalesOrderLine line = new SalesOrderLine();
            line.setId(UUID.randomUUID());
            line.setOrderId(order.getId());
            line.setLineNo(i + 1);
            line.setProductId(product.getId());
            line.setUnitCode(c.enteredUnit() != null ? c.enteredUnit() : product.getBaseUnit());
            line.setQuantity(in1.quantity());
            line.setBaseQuantity(TradePriceService.baseQuantity(in1.quantity(), c.baseQuantity()));
            line.setVatRate(product.getVatRate());
            line.setDiscountPct(discount(in1.discountPct()));
            if (in1.netPrice() != null) {
                line.setNetPrice(PriceRules.netPrice(in1.netPrice()));
                line.setPriceSource("MANUAL");
            } else {
                ResolvedLine r = resolved.get(priced++);
                // the counterparty discount is already inside the resolved price: only a line discount is applied here
                line.setNetPrice(r.unitNetPrice() == null ? null : PriceRules.netPrice(r.unitNetPrice()));
                line.setPriceSource(r.priceSource());
            }
            if (line.getNetPrice() != null) {
                BigDecimal net = SalesOrderTotals.fits(
                        SalesOrderTotals.lineNet(line.getNetPrice(), line.getQuantity(), line.getDiscountPct()));
                BigDecimal vat = SalesOrderTotals.lineVat(net, line.getVatRate());
                line.setLineNet(net);
                line.setLineVat(vat);
                line.setLineGross(net.add(vat));
            }
            out.add(line);
        }
        return out;
    }

    private static LocalDate bounded(LocalDate date, String field) {
        if (date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE)) {
            throw new ValidationException("PRICE_PERIOD_INVALID", field + " is out of range",
                    List.of(new FieldViolation(field, "PRICE_PERIOD_INVALID", field + " must be between 2000-01-01 and 2100-12-31")));
        }
        return date;
    }

    private static BigDecimal discount(BigDecimal raw) {
        if (raw == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (raw.signum() < 0 || (long) raw.precision() - raw.scale() > 3 || raw.scale() > 12
                || raw.setScale(2, RoundingMode.HALF_EVEN).compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new BadRequestException("discountPct must be between 0 and 100");
        }
        return raw.setScale(2, RoundingMode.HALF_EVEN);
    }

    private static String text(String raw, int max, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.trim();
        if (t.length() > max) {
            throw new BadRequestException(field + " is longer than " + max + " characters");
        }
        return t;
    }

    private static String address(Counterparty c) {
        List<String> parts = new ArrayList<>();
        for (String s : new String[] {c.getStreet(), ((c.getPostalCode() == null ? "" : c.getPostalCode() + " ")
                + (c.getCity() == null ? "" : c.getCity())).trim(), c.getCountry()}) {
            if (s != null && !s.isBlank()) {
                parts.add(s.trim());
            }
        }
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private SalesOrder lock(UUID id) {
        return orders.lockByIdAndCompanyId(id, Caller.companyId()).orElseThrow(SalesOrderService::notFound);
    }

    private static void requireStatus(SalesOrder order, String verb, String... allowed) {
        for (String s : allowed) {
            if (s.equals(order.getStatus())) {
                return;
            }
        }
        throw new ConflictException(SALES_ORDER_INVALID_TRANSITION,
                "Cannot " + verb + " an order in status " + order.getStatus());
    }

    private void touch(SalesOrder order) {
        order.setUpdatedAt(clock.instant());
        order.setUpdatedBy(Caller.actor());
    }

    private static NotFoundException notFound() {
        return new NotFoundException(SALES_ORDER_NOT_FOUND, "Sales order not found");
    }

    // ------------------------------------------------------------------------------------------------ view

    private SalesOrderView view(SalesOrder order, List<SalesOrderLine> lines) {
        UUID company = order.getCompanyId();
        Map<UUID, Product> byId = products.findAll(company, lines.stream().map(SalesOrderLine::getProductId).toList())
                .stream().collect(Collectors.toMap(Product::getId, p -> p));
        Warehouse warehouse = warehouses.findById(order.getWarehouseId()).orElse(null);
        String cpName = order.getCpName() != null ? order.getCpName()
                : counterparties.require(company, order.getCounterpartyId()).getName();
        boolean showStock = OPEN.contains(order.getStatus());
        Map<UUID, Level> levels = showStock
                ? availability.compute(company, order.getWarehouseId(), byId.keySet(), order.getId()) : Map.of();
        Map<UUID, Long> wanted = new LinkedHashMap<>(); // what this order still has to issue, per product
        for (SalesOrderLine l : lines) {
            wanted.merge(l.getProductId(), (long) Math.max(0, l.getBaseQuantity() - l.getIssuedBase()), Long::sum);
        }
        boolean cost = CostVisibility.canSeeCost();
        List<LineView> views = new ArrayList<>(lines.size());
        for (SalesOrderLine l : lines) {
            Product p = byId.get(l.getProductId());
            BigDecimal unitCost = null;
            BigDecimal margin = null;
            Boolean below = null;
            if (cost && p != null && p.getUnitCost() != null && p.getUnitCost().signum() > 0) {
                unitCost = p.getUnitCost().multiply(BigDecimal.valueOf(l.getBaseQuantity() / l.getQuantity()))
                        .setScale(4, RoundingMode.HALF_EVEN);
                if (l.getNetPrice() != null) {
                    BigDecimal effective = l.getNetPrice().multiply(BigDecimal.ONE.subtract(
                            l.getDiscountPct().divide(BigDecimal.valueOf(100))));
                    below = effective.compareTo(unitCost) < 0;
                    if (effective.signum() > 0) {
                        margin = effective.subtract(unitCost).multiply(BigDecimal.valueOf(100))
                                .divide(effective, 2, RoundingMode.HALF_EVEN);
                    }
                }
            }
            Level level = levels.get(l.getProductId());
            views.add(new LineView(l.getId().toString(), l.getLineNo(), l.getProductId().toString(),
                    p == null ? null : p.getSku(), p == null ? null : p.getName(), l.getUnitCode(), l.getQuantity(),
                    l.getBaseQuantity(), l.getIssuedBase(), l.getInvoicedBase(), l.getNetPrice(), l.getDiscountPct(),
                    l.getPriceSource(),
                    l.getVatRate(), l.getLineNet(), l.getLineVat(), l.getLineGross(), unitCost, margin, below,
                    level == null ? null : level.now(), level == null ? null : level.afterOtherOrders(),
                    level == null ? null : wanted.get(l.getProductId()) > level.afterOtherOrders()));
        }
        List<DocRef> docs = jdbc.query("""
                SELECT id, number, type, status FROM stock_documents
                WHERE owner_company_id = :company AND sales_order_id = :id ORDER BY doc_date, id
                """, new MapSqlParameterSource("id", order.getId()).addValue("company", company), (rs, i) -> new DocRef(rs.getString("id"),
                rs.getString("number"), rs.getString("type"), rs.getString("status")));
        return new SalesOrderView(order.getId().toString(), order.getNumber(), order.getStatus(),
                order.getCounterpartyId().toString(), cpName, order.getWarehouseId().toString(),
                warehouse == null ? null : warehouse.getCode(), order.getOrderDate(), order.getDueDate(),
                order.getPaymentTermDays(), order.getCustomerRef(), order.getNote(), order.getTotalNet(),
                order.getTotalVat(), order.getTotalGross(), order.getInvoiceStatus(), order.getAdvanceGross(), views,
                docs, order.getDelivery().view());
    }
}
