package com.marianciuc.nexifly.inventory.trade.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.DocumentNumbering;
import com.marianciuc.nexifly.inventory.partner.Counterparty;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService;
import com.marianciuc.nexifly.inventory.partner.CounterpartyService.Kind;
import com.marianciuc.nexifly.inventory.product.Product;
import com.marianciuc.nexifly.inventory.product.ProductService;
import com.marianciuc.nexifly.inventory.product.UnitService;
import com.marianciuc.nexifly.inventory.stock.Warehouse;
import com.marianciuc.nexifly.inventory.stock.WarehouseRepository;
import com.marianciuc.nexifly.inventory.trade.price.PriceRules;
import com.marianciuc.nexifly.inventory.trade.price.TradePriceService;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.DocRef;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.LineInput;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.LineView;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderInput;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderSummary;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderDtos.PurchaseOrderView;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderPdfRenderer.PdfLine;
import com.marianciuc.nexifly.inventory.trade.purchase.PurchaseOrderPdfRenderer.PurchaseOrderPdf;
import com.marianciuc.nexifly.inventory.trade.sales.SalesOrderTotals;

/**
 * Purchase orders (ZZ). A draft takes the typed price of a line or the last purchase price of the product; sending
 * numbers the order and snapshots the supplier. Orders never move stock: PZ documents receive them.
 */
@Service
public class PurchaseOrderService {

    public static final String PURCHASE_ORDER_NOT_FOUND = "PURCHASE_ORDER_NOT_FOUND";
    public static final String PURCHASE_ORDER_NOT_EDITABLE = "PURCHASE_ORDER_NOT_EDITABLE";
    public static final String PURCHASE_ORDER_INVALID_TRANSITION = "PURCHASE_ORDER_INVALID_TRANSITION";
    public static final String PURCHASE_ORDER_PRICE_MISSING = "PURCHASE_ORDER_PRICE_MISSING";
    public static final String PURCHASE_ORDER_EMPTY = "PURCHASE_ORDER_EMPTY";
    public static final String PURCHASE_ORDER_OPEN_DOCUMENT = "PURCHASE_ORDER_OPEN_DOCUMENT";
    public static final String PURCHASE_ORDER_PRODUCT_ARCHIVED = "PURCHASE_ORDER_PRODUCT_ARCHIVED";

    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);
    private static final Set<String> STATUSES = Set.of(PurchaseOrder.DRAFT, PurchaseOrder.SENT,
            PurchaseOrder.PARTIALLY_RECEIVED, PurchaseOrder.RECEIVED, PurchaseOrder.CANCELLED, PurchaseOrder.CLOSED);

    /** The PDF of an order and the file name to offer. */
    public record Pdf(String fileName, byte[] content) {
    }

    private final PurchaseOrderRepository orders;
    private final PurchaseOrderLineRepository lineRepository;
    private final CounterpartyService counterparties;
    private final ProductService products;
    private final UnitService units;
    private final WarehouseRepository warehouses;
    private final DocumentNumbering numbering;
    private final LastPurchasePrice lastPrice;
    private final PurchaseOrderPdfRenderer renderer;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public PurchaseOrderService(PurchaseOrderRepository orders, PurchaseOrderLineRepository lineRepository,
                                CounterpartyService counterparties, ProductService products, UnitService units,
                                WarehouseRepository warehouses, DocumentNumbering numbering, LastPurchasePrice lastPrice,
                                PurchaseOrderPdfRenderer renderer, NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.orders = orders;
        this.lineRepository = lineRepository;
        this.counterparties = counterparties;
        this.products = products;
        this.units = units;
        this.warehouses = warehouses;
        this.numbering = numbering;
        this.lastPrice = lastPrice;
        this.renderer = renderer;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ commands

    @Transactional
    public PurchaseOrderView create(PurchaseOrderInput in) {
        UUID company = Caller.companyId();
        PurchaseOrder order = new PurchaseOrder();
        order.setId(UUID.randomUUID());
        order.setCompanyId(company);
        order.setStatus(PurchaseOrder.DRAFT);
        order.setCreatedAt(clock.instant());
        order.setCreatedBy(Caller.actor());
        List<PurchaseOrderLine> lines = fill(order, in);
        orders.saveAndFlush(order);
        lineRepository.saveAll(lines);
        return view(order, lines);
    }

    @Transactional
    public PurchaseOrderView update(UUID id, PurchaseOrderInput in) {
        PurchaseOrder order = lock(id);
        if (!PurchaseOrder.DRAFT.equals(order.getStatus())) {
            throw new ConflictException(PURCHASE_ORDER_NOT_EDITABLE, "Only a draft order can be edited");
        }
        List<PurchaseOrderLine> lines = fill(order, in);
        lineRepository.deleteByOrderId(order.getId());
        lineRepository.flush();
        orders.saveAndFlush(order);
        lineRepository.saveAll(lines);
        return view(order, lines);
    }

    @Transactional
    public PurchaseOrderView send(UUID id) {
        PurchaseOrder order = lock(id);
        requireStatus(order, "send", PurchaseOrder.DRAFT);
        List<PurchaseOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        if (lines.isEmpty()) {
            throw new ValidationException(PURCHASE_ORDER_EMPTY, "The order has no lines");
        }
        Counterparty cp = counterparties.requireActive(order.getCompanyId(), order.getCounterpartyId(), Kind.SUPPLIER);
        Map<UUID, Product> current = products.findAll(order.getCompanyId(),
                lines.stream().map(PurchaseOrderLine::getProductId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        for (PurchaseOrderLine line : lines) {
            Product product = current.get(line.getProductId());
            if (product != null && Product.ARCHIVED.equals(product.getStatus())) {
                throw new ValidationException(PURCHASE_ORDER_PRODUCT_ARCHIVED,
                        "Product " + product.getSku() + " is archived");
            }
            if (line.getNetPrice() == null) {
                throw new ValidationException(PURCHASE_ORDER_PRICE_MISSING, "Line " + line.getLineNo() + " has no price",
                        List.of(new FieldViolation("lines[" + (line.getLineNo() - 1) + "].netPrice",
                                PURCHASE_ORDER_PRICE_MISSING, "A price is required to send the order")));
            }
        }
        order.setNumber(numbering.next(order.getCompanyId(), "ZZ"));
        order.setCpName(cp.getName());
        order.setCpNip(cp.getNip());
        order.setCpAddress(address(cp));
        order.setStatus(PurchaseOrder.SENT);
        order.setSentAt(clock.instant());
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lines);
    }

    @Transactional
    public PurchaseOrderView cancel(UUID id) {
        PurchaseOrder order = lock(id);
        requireStatus(order, "cancel", PurchaseOrder.DRAFT, PurchaseOrder.SENT);
        requireNoDraftDocument(order);
        order.setStatus(PurchaseOrder.CANCELLED);
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lineRepository.findByOrderIdOrderByLineNo(order.getId()));
    }

    @Transactional
    public PurchaseOrderView close(UUID id) {
        PurchaseOrder order = lock(id);
        requireStatus(order, "close", PurchaseOrder.PARTIALLY_RECEIVED);
        requireNoDraftDocument(order);
        order.setStatus(PurchaseOrder.CLOSED);
        order.setClosedAt(clock.instant());
        touch(order);
        orders.saveAndFlush(order);
        return view(order, lineRepository.findByOrderIdOrderByLineNo(order.getId()));
    }

    private void requireNoDraftDocument(PurchaseOrder order) {
        Boolean open = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM stock_documents WHERE owner_company_id = :company
                                                    AND purchase_order_id = :id AND status = 'DRAFT')
                """, new MapSqlParameterSource("id", order.getId()).addValue("company", order.getCompanyId()),
                Boolean.class);
        if (Boolean.TRUE.equals(open)) {
            throw new ConflictException(PURCHASE_ORDER_OPEN_DOCUMENT,
                    "The order has a draft receipt document; delete it first");
        }
    }

    // ------------------------------------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PurchaseOrderView get(UUID id) {
        PurchaseOrder order = requireOwn(Caller.companyId(), id);
        return view(order, lineRepository.findByOrderIdOrderByLineNo(order.getId()));
    }

    /** The company's order with this id; another company's id is 404 as well. */
    @Transactional(readOnly = true)
    public PurchaseOrder requireOwn(UUID companyId, UUID id) {
        return orders.findByIdAndCompanyId(id, companyId).orElseThrow(PurchaseOrderService::notFound);
    }

    @Transactional(readOnly = true)
    public Page<PurchaseOrderSummary> list(String status, UUID counterpartyId, LocalDate from, LocalDate to,
                                           Pageable pageable) {
        String wanted = status == null || status.isBlank() ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!wanted.isEmpty() && !STATUSES.contains(wanted)) {
            throw new BadRequestException("Unknown status " + status);
        }
        for (LocalDate d : new LocalDate[] {from, to}) {
            if (d != null && (d.isBefore(MIN_DATE) || d.isAfter(MAX_DATE))) {
                throw new BadRequestException("from and to must be between 2000-01-01 and 2100-12-31");
            }
        }
        MapSqlParameterSource p = new MapSqlParameterSource("company", Caller.companyId()).addValue("status", wanted)
                .addValue("cp", counterpartyId).addValue("from", from).addValue("to", to)
                .addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        String where = """
                WHERE o.company_id = :company AND (:status = '' OR o.status = :status)
                  AND (CAST(:cp AS uuid) IS NULL OR o.counterparty_id = CAST(:cp AS uuid))
                  AND (CAST(:from AS date) IS NULL OR o.order_date >= CAST(:from AS date))
                  AND (CAST(:to AS date) IS NULL OR o.order_date <= CAST(:to AS date))
                """;
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM purchase_orders o " + where, p, Long.class);
        List<PurchaseOrderSummary> rows = jdbc.query("""
                SELECT o.id, o.number, o.status, o.counterparty_id, COALESCE(o.cp_name, c.name) AS cp_name,
                       o.warehouse_id, o.order_date, o.expected_date, o.total_net, o.total_gross,
                       (SELECT COUNT(*) FROM purchase_order_lines l WHERE l.order_id = o.id) AS line_count
                FROM purchase_orders o JOIN counterparties c ON c.id = o.counterparty_id
                """ + where + " ORDER BY o.order_date DESC, o.created_at DESC, o.id LIMIT :limit OFFSET :offset", p,
                (rs, i) -> new PurchaseOrderSummary(rs.getString("id"), rs.getString("number"), rs.getString("status"),
                        rs.getString("counterparty_id"), rs.getString("cp_name"), rs.getString("warehouse_id"),
                        rs.getObject("order_date", LocalDate.class), rs.getObject("expected_date", LocalDate.class),
                        rs.getBigDecimal("total_net"), rs.getBigDecimal("total_gross"), rs.getInt("line_count")));
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    /** The PDF of a numbered order; a draft has no number and is refused. */
    @Transactional(readOnly = true)
    public Pdf pdf(UUID id) {
        PurchaseOrder order = requireOwn(Caller.companyId(), id);
        if (order.getNumber() == null) {
            throw new ConflictException(PURCHASE_ORDER_INVALID_TRANSITION, "A draft order has no PDF; send it first");
        }
        List<PurchaseOrderLine> lines = lineRepository.findByOrderIdOrderByLineNo(order.getId());
        Map<UUID, Product> byId = products.findAll(order.getCompanyId(),
                lines.stream().map(PurchaseOrderLine::getProductId).toList()).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        Warehouse warehouse = warehouses.findById(order.getWarehouseId()).orElse(null);
        Map<String, String> labels = new HashMap<>();
        List<PdfLine> rows = new ArrayList<>(lines.size());
        for (PurchaseOrderLine l : lines) {
            Product p = byId.get(l.getProductId());
            rows.add(new PdfLine(p == null ? "" : p.getName(), p == null ? null : p.getSku(),
                    labels.computeIfAbsent(l.getUnitCode(), products::unitLabel), l.getQuantity(), price(l.getNetPrice()),
                    l.getVatRate(), money(l.getLineNet())));
        }
        String place = warehouse == null ? null : warehouse.getAddress() == null || warehouse.getAddress().isBlank()
                ? warehouse.getName() : warehouse.getName() + ", " + warehouse.getAddress();
        String[] buyer = buyer(order.getCompanyId());
        PurchaseOrderPdf data = new PurchaseOrderPdf(order.getNumber(), order.getStatus(), buyer[0], buyer[1],
                order.getOrderDate().toString(),
                order.getExpectedDate() == null ? null : order.getExpectedDate().toString(), order.getSupplierRef(),
                order.getCpName(), order.getCpNip(), order.getCpAddress(), place, order.getNote(), rows,
                money(order.getTotalNet()), money(order.getTotalVat()), money(order.getTotalGross()));
        return new Pdf(order.getNumber().replace('/', '-') + ".pdf", renderer.render(data));
    }

    /**
     * The ordering company (name, NIP) from the local seller directory; {name, nip} are null when the company has no
     * row there. A proper company-requisites source comes with invoices in a later work stream.
     */
    private String[] buyer(UUID company) {
        return jdbc.query("SELECT name, nip FROM seller_profiles WHERE company_id = :company",
                new MapSqlParameterSource("company", company), rs -> {
                    if (!rs.next()) {
                        return new String[] {null, null};
                    }
                    String nip = rs.getString("nip");
                    return new String[] {rs.getString("name"), nip == null || nip.isBlank() ? null : nip};
                });
    }

    private static String money(BigDecimal v) {
        return v == null ? "" : v.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }

    /** At least two decimals, up to the four of the stored price. */
    private static String price(BigDecimal v) {
        if (v == null) {
            return "";
        }
        BigDecimal t = v.stripTrailingZeros();
        return t.setScale(Math.max(2, t.scale()), RoundingMode.HALF_EVEN).toPlainString();
    }

    // ------------------------------------------------------------------------------------------------ status function

    /**
     * Status of a sent order from its lines (used by the receipt documents): CLOSED and CANCELLED (and a DRAFT) stay;
     * nothing received is SENT, every line received in full (or over) is RECEIVED, anything between is PARTIALLY_RECEIVED.
     */
    static void recompute(PurchaseOrder order, List<PurchaseOrderLine> lines) {
        String s = order.getStatus();
        if (!PurchaseOrder.SENT.equals(s) && !PurchaseOrder.PARTIALLY_RECEIVED.equals(s)
                && !PurchaseOrder.RECEIVED.equals(s)) {
            return;
        }
        long received = lines.stream().mapToLong(PurchaseOrderLine::getReceivedBase).sum();
        if (received == 0) {
            order.setStatus(PurchaseOrder.SENT);
        } else if (lines.stream().allMatch(l -> l.getReceivedBase() >= l.getBaseQuantity())) {
            order.setStatus(PurchaseOrder.RECEIVED);
        } else {
            order.setStatus(PurchaseOrder.PARTIALLY_RECEIVED);
        }
    }

    // ------------------------------------------------------------------------------------------------ building

    /** Validates the input and fills {@code order} and its new lines; nothing is saved here. */
    private List<PurchaseOrderLine> fill(PurchaseOrder order, PurchaseOrderInput in) {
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
        Counterparty cp = counterparties.requireActive(company, in.counterpartyId(), Kind.SUPPLIER);
        warehouses.findById(in.warehouseId()).filter(w -> company.equals(w.getOwnerCompanyId()))
                .orElseThrow(() -> new NotFoundException("WAREHOUSE_NOT_FOUND", "Warehouse not found"));
        LocalDate orderDate = in.orderDate() != null ? bounded(in.orderDate(), "orderDate")
                : LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        if (in.expectedDate() != null) {
            bounded(in.expectedDate(), "expectedDate");
            if (in.expectedDate().isBefore(orderDate)) {
                throw new ValidationException("PRICE_PERIOD_INVALID", "expectedDate is before orderDate",
                        List.of(new FieldViolation("expectedDate", "PRICE_PERIOD_INVALID",
                                "expectedDate must not be before orderDate")));
            }
        }
        order.setCounterpartyId(cp.getId());
        order.setWarehouseId(in.warehouseId());
        order.setOrderDate(orderDate);
        order.setExpectedDate(in.expectedDate()); // never defaulted
        order.setSupplierRef(text(in.supplierRef(), 64, "supplierRef"));
        order.setNote(text(in.note(), 2000, "note"));
        touch(order);

        List<PurchaseOrderLine> lines = lines(order, in, cp);
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal vat = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (PurchaseOrderLine line : lines) {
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

    private List<PurchaseOrderLine> lines(PurchaseOrder order, PurchaseOrderInput in, Counterparty cp) {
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
                throw new ValidationException(PURCHASE_ORDER_PRODUCT_ARCHIVED, "Product " + p.getSku() + " is archived");
            }
        }
        Map<UUID, String> labels = new HashMap<>();
        Map<String, UnitService.Converted> factors = new HashMap<>(); // one conversion per distinct (product, unit)
        // one query for every product that has a line without a typed price
        Map<UUID, BigDecimal> lastPrices = lastPrice.findAll(order.getCompanyId(), cp.getId(), input.stream()
                .filter(l -> l.netPrice() == null).map(LineInput::productId).collect(Collectors.toSet()));
        List<PurchaseOrderLine> out = new ArrayList<>(input.size());
        for (int i = 0; i < input.size(); i++) {
            LineInput in1 = input.get(i);
            Product product = found.get(in1.productId());
            UnitService.Converted c = factors.computeIfAbsent(product.getId() + "/" + in1.unit(),
                    k -> units.toBase(product.getId(), product.getBaseUnit(),
                            labels.computeIfAbsent(product.getId(), id -> products.unitLabel(product.getBaseUnit())),
                            in1.unit(), 1, null));
            PurchaseOrderLine line = new PurchaseOrderLine();
            line.setId(UUID.randomUUID());
            line.setOrderId(order.getId());
            line.setLineNo(i + 1);
            line.setProductId(product.getId());
            line.setUnitCode(c.enteredUnit() != null ? c.enteredUnit() : product.getBaseUnit());
            line.setQuantity(in1.quantity());
            line.setBaseQuantity(TradePriceService.baseQuantity(in1.quantity(), c.baseQuantity()));
            line.setVatRate(product.getVatRate());
            if (in1.netPrice() != null) {
                line.setNetPrice(PriceRules.netPrice(in1.netPrice()));
            } else {
                BigDecimal perBase = lastPrices.get(product.getId());
                if (perBase != null) {
                    line.setNetPrice(PriceRules.netPrice(
                            perBase.multiply(BigDecimal.valueOf(c.baseQuantity())).setScale(4, RoundingMode.HALF_EVEN)));
                }
            }
            if (line.getNetPrice() != null) {
                BigDecimal net = SalesOrderTotals.fits(
                        SalesOrderTotals.lineNet(line.getNetPrice(), line.getQuantity(), BigDecimal.ZERO));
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
                    List.of(new FieldViolation(field, "PRICE_PERIOD_INVALID",
                            field + " must be between 2000-01-01 and 2100-12-31")));
        }
        return date;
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

    private PurchaseOrder lock(UUID id) {
        return orders.lockByIdAndCompanyId(id, Caller.companyId()).orElseThrow(PurchaseOrderService::notFound);
    }

    private static void requireStatus(PurchaseOrder order, String verb, String... allowed) {
        for (String s : allowed) {
            if (s.equals(order.getStatus())) {
                return;
            }
        }
        throw new ConflictException(PURCHASE_ORDER_INVALID_TRANSITION,
                "Cannot " + verb + " an order in status " + order.getStatus());
    }

    private void touch(PurchaseOrder order) {
        order.setUpdatedAt(clock.instant());
        order.setUpdatedBy(Caller.actor());
    }

    private static NotFoundException notFound() {
        return new NotFoundException(PURCHASE_ORDER_NOT_FOUND, "Purchase order not found");
    }

    // ------------------------------------------------------------------------------------------------ view

    private PurchaseOrderView view(PurchaseOrder order, List<PurchaseOrderLine> lines) {
        UUID company = order.getCompanyId();
        Map<UUID, Product> byId = products.findAll(company, lines.stream().map(PurchaseOrderLine::getProductId).toList())
                .stream().collect(Collectors.toMap(Product::getId, p -> p));
        Warehouse warehouse = warehouses.findById(order.getWarehouseId()).orElse(null);
        String cpName = order.getCpName() != null ? order.getCpName()
                : counterparties.require(company, order.getCounterpartyId()).getName();
        List<LineView> views = new ArrayList<>(lines.size());
        for (PurchaseOrderLine l : lines) {
            Product p = byId.get(l.getProductId());
            views.add(new LineView(l.getId().toString(), l.getLineNo(), l.getProductId().toString(),
                    p == null ? null : p.getSku(), p == null ? null : p.getName(), l.getUnitCode(), l.getQuantity(),
                    l.getBaseQuantity(), l.getReceivedBase(), Math.max(0, l.getReceivedBase() - l.getBaseQuantity()),
                    l.getNetPrice(), l.getVatRate(), l.getLineNet(), l.getLineVat(), l.getLineGross()));
        }
        List<DocRef> docs = jdbc.query("""
                SELECT id, number, type, status FROM stock_documents
                WHERE owner_company_id = :company AND purchase_order_id = :id ORDER BY doc_date, id
                """, new MapSqlParameterSource("id", order.getId()).addValue("company", company),
                (rs, i) -> new DocRef(rs.getString("id"), rs.getString("number"), rs.getString("type"),
                        rs.getString("status")));
        return new PurchaseOrderView(order.getId().toString(), order.getNumber(), order.getStatus(),
                order.getCounterpartyId().toString(), cpName, order.getWarehouseId().toString(),
                warehouse == null ? null : warehouse.getCode(), order.getOrderDate(), order.getExpectedDate(),
                order.getSupplierRef(), order.getNote(), order.getTotalNet(), order.getTotalVat(), order.getTotalGross(),
                views, docs);
    }
}
