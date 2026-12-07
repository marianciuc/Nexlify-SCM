package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.company.CompanyData;
import com.marianciuc.nexifly.billing.company.CompanyDirectory;
import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.billing.company.CompanyProfileUnavailableException;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.AdvanceRemainder;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.Deduction;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.RatePart;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.Settlement;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceSummary;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.IssueInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.OrderInvoicing;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.OrderLineInvoiced;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.PlannedLine;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.SaleDates;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceLookup;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSourceType;
import com.marianciuc.nexifly.billing.invoice.InvoiceStateMachine;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.web.PageResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pro forma, advance (ZAL), VAT and settlement (ROZ) invoices a company issues to its own customer from a sales order (spec §4.2–4.4, §11).
 * Issuing is one transaction: order lock → inventory snapshot → plan → number → save. Inventory down → 503 before
 * any number is taken (the rollback would return it anyway). Never uses {@code InvoiceCalculator}/{@code InvoiceFactory}
 * (the marketplace path stays unchanged) and never publishes {@code InvoiceIssued}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DirectInvoiceService {

    static final Set<String> PAYMENT_METHODS = Set.of("PRZELEW", "GOTOWKA", "KARTA");
    /** Order statuses a pro forma may be issued in (spec §4.4). */
    static final Set<String> PROFORMA_STATUSES = Set.of("DRAFT", "CONFIRMED", "PARTIALLY_ISSUED", "ISSUED");
    /** Order statuses a VAT invoice may be issued in: anything with posted WZ, i.e. not DRAFT and not CANCELLED. */
    static final Set<String> DIRECT_STATUSES = Set.of("CONFIRMED", "PARTIALLY_ISSUED", "ISSUED", "CLOSED");
    /** Order statuses an advance may be issued in: confirmed and not fully issued yet. */
    static final Set<String> ADVANCE_STATUSES = Set.of("CONFIRMED", "PARTIALLY_ISSUED");

    private final OrderLock orderLock;
    private final InventoryClient inventory;
    private final InvoicedQuantities invoiced;
    private final InvoiceAdvanceRepository advances;
    private final DocumentNumbers numbers;
    private final CompanyDirectory companies;
    private final InvoiceRepository invoices;
    private final InvoiceLookup lookup;
    private final DirectInvoiceViews views;
    private final DirectInvoiceEvents events;
    private final EntityManager em;
    private final Clock clock;

    @Transactional
    public DirectInvoiceView issue(IssueInput in) {
        CurrentUser user = TenantContext.require();
        UUID company = TenantContext.requireCompanyId();
        if (in == null || in.salesOrderId() == null) {
            throw new BadRequestException("salesOrderId is required");
        }
        InvoiceKind kind = issuableKind(in.kind());
        String paymentMethod = paymentMethod(in.paymentMethod());
        LocalDate issueDate = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        BigDecimal advanceGross = kind == InvoiceKind.ADVANCE ? advanceAmount(in.amountGross()) : null;
        if (kind == InvoiceKind.ADVANCE && (in.paidAt() == null || in.paidAt().isAfter(issueDate))) {
            throw DirectInvoiceErrors.advanceAmountInvalid("paidAt is required and must not be after today");
        }

        orderLock.lock(in.salesOrderId());
        InvoiceSource src = inventory.fetch(company, in.salesOrderId());
        if (src.counterparty() == null) {
            throw DirectInvoiceErrors.unavailable("inventory sent the order without its counterparty");
        }
        Terms terms = new Terms(paymentMethod, Boolean.TRUE.equals(in.splitPayment()));
        Invoice inv = switch (kind) {
            case ADVANCE -> advance(company, src, terms, advanceGross, in.paidAt());
            case PROFORMA -> proforma(company, src, terms, issueDate);
            default -> direct(company, src, terms);
        };
        log.info("Direct invoice {} ({}, {}) issued for sales order {} of company {}", inv.getNumber(), kind,
                inv.getFaKind(), src.orderId(), company);
        return views.view(inv, user);
    }

    /** Pro forma: every order line in full; no event lines. */
    private Invoice proforma(UUID company, InvoiceSource src, Terms terms, LocalDate issueDate) {
        if (!PROFORMA_STATUSES.contains(src.status())) {
            throw DirectInvoiceErrors.orderStatusInvalid(InvoiceKind.PROFORMA.name(), src.status());
        }
        List<PlannedLine> plan = DirectInvoiceMath.planProforma(src);
        if (plan.isEmpty()) {
            throw DirectInvoiceErrors.nothingToInvoice();
        }
        requireProducts(src, plan);
        Invoice inv = header(company, InvoiceKind.PROFORMA, src, terms);
        inv.setSaleDate(issueDate);
        dueIn(inv, src, issueDate);
        addPlanned(inv, plan);
        invoices.save(inv);
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);
        return inv;
    }

    /**
     * VAT invoice of what is issued and not yet invoiced; a settlement invoice (ROZ) when unconsumed advance remains,
     * its {@code net/vat/gross} then the amounts due after the FIFO deduction (plan decision 4, relaxed: deduction is
     * exact in gross only, its net/VAT follow the invoice so that nothing due is negative — see {@link AdvanceMath}).
     */
    private Invoice direct(UUID company, InvoiceSource src, Terms terms) {
        if (!DIRECT_STATUSES.contains(src.status())) {
            throw DirectInvoiceErrors.orderStatusInvalid(InvoiceKind.DIRECT.name(), src.status());
        }
        AdvanceLedger ledger = ledger(company, src.orderId());
        if (ledger.gross().signum() > 0 && ledger.gross().compareTo(orderGross(src)) >= 0) {
            throw DirectInvoiceErrors.orderCoveredByAdvances();
        }
        List<PlannedLine> plan = DirectInvoiceMath.planDirect(src, invoiced.byOrderLine(company, src.orderId()));
        if (plan.isEmpty()) {
            throw DirectInvoiceErrors.nothingToInvoice();
        }
        requireProducts(src, plan);
        List<AdvanceRemainder> open = ledger.open();
        open.stream().map(AdvanceRemainder::advanceInvoiceId).distinct().map(ledger::advance)
                .filter(a -> a.getKsefStatus() == KsefStatus.PENDING || a.getKsefStatus() == KsefStatus.SENT)
                .findFirst().ifPresent(a -> {
                    throw DirectInvoiceErrors.ksefInProgress(a.getNumber());
                });
        Settlement settlement = AdvanceMath.settle(open, DirectInvoiceMath.totals(plan));

        LocalDate issueDate = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        SaleDates sale = DirectInvoiceMath.saleDates(src.issues(), DirectInvoiceMath.ranges(plan));
        Invoice inv = header(company, InvoiceKind.DIRECT, src, terms);
        inv.setFaKind(open.isEmpty() ? "VAT" : "ROZ");
        inv.setSaleDate(sale.to() != null ? sale.to() : issueDate);
        inv.setSaleDateFrom(sale.from());
        dueIn(inv, src, issueDate);
        addPlanned(inv, plan);
        // the amounts due after the deduction per VAT code: never negative, net + VAT = gross
        inv.setNet(settlement.dueNet());
        inv.setVat(settlement.dueVat());
        inv.setGross(settlement.dueNet().add(settlement.dueVat()));
        invoices.save(inv);
        for (Deduction d : settlement.deductions()) {
            InvoiceAdvance row = new InvoiceAdvance();
            row.setId(UUID.randomUUID());
            row.setInvoiceId(inv.getId());
            row.setAdvanceInvoiceId(d.advanceInvoiceId());
            row.setVatCode(d.vatCode());
            row.setGross(d.gross());
            row.setNet(d.net());
            row.setVat(d.vat());
            advances.save(row);
        }
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);
        return inv;
    }

    /**
     * Advance invoice (ZAL): the amount split over the order's VAT codes, one line per code. Σ advances may not exceed
     * the order's gross; the event carries whether they now cover it.
     */
    private Invoice advance(UUID company, InvoiceSource src, Terms terms, BigDecimal amount, LocalDate paidAt) {
        if (!ADVANCE_STATUSES.contains(src.status())) {
            throw DirectInvoiceErrors.orderStatusInvalid(InvoiceKind.ADVANCE.name(), src.status());
        }
        for (InvoiceSource.Line l : src.lines()) {
            if (l.lineNet() == null) {
                throw DirectInvoiceErrors.priceMissing(l.lineNo());
            }
        }
        BigDecimal orderGross = orderGross(src);
        BigDecimal existing = ledger(company, src.orderId()).gross();
        BigDecimal after = existing.add(amount);
        List<RatePart> parts = AdvanceMath.split(amount, orderGrossByCode(src));
        if (parts.isEmpty() || orderGross.signum() <= 0) {
            throw DirectInvoiceErrors.orderWithoutValue();
        }
        if (after.compareTo(orderGross) > 0) {
            throw DirectInvoiceErrors.advanceExceedsOrder(Amounts.str(existing), Amounts.str(amount),
                    Amounts.str(orderGross));
        }
        Invoice inv = header(company, InvoiceKind.ADVANCE, src, terms);
        inv.setFaKind("ZAL");
        inv.setAdvancePaidAt(paidAt);
        inv.setSaleDate(paidAt);
        BigDecimal net = Amounts.ZERO;
        BigDecimal vat = Amounts.ZERO;
        for (RatePart p : parts) {
            InvoiceLine l = new InvoiceLine();
            l.setId(UUID.randomUUID());
            l.setName("Zaliczka na poczet zamówienia " + src.number() + " (" + p.vatCode() + " %)");
            l.setQuantity(BigDecimal.ONE);
            l.setUnit("usł.");
            l.setUnitPriceNet(p.net().setScale(4, java.math.RoundingMode.HALF_EVEN));
            l.setVatCode(p.vatCode());
            l.setVatRate(DirectInvoiceMath.rateOf(p.vatCode()));
            l.setNet(p.net());
            l.setVat(p.vat());
            l.setGross(p.gross());
            inv.addLine(l);
            net = net.add(p.net());
            vat = vat.add(p.vat());
        }
        inv.setNet(net);
        inv.setVat(vat);
        inv.setGross(Amounts.scale(amount));
        invoices.save(inv);
        events.issued(inv, List.of(), after.compareTo(orderGross) >= 0);
        return inv;
    }

    @Transactional
    public DirectInvoiceView cancel(UUID id) {
        Invoice inv = require(id);
        if (inv.getSalesOrderId() != null) {
            orderLock.lock(inv.getSalesOrderId());
        }
        if (!DirectInvoiceViews.cancellable(inv)) {
            throw DirectInvoiceErrors.cancelNotAllowed(inv.getKsefStatus().name());
        }
        if (views.deductedByLiveSettlement(inv)) {
            throw DirectInvoiceErrors.advanceDeducted();
        }
        inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.CANCELLED));
        invoices.save(inv);
        // inventory reads the coverage only from ADVANCE events; a cancelled ROZ frees its deductions by its status
        boolean covered = inv.getKind() == InvoiceKind.ADVANCE && inv.getSalesOrderId() != null
                && covered(inv.getIssuerCompanyId(), inv.getSalesOrderId());
        events.cancelled(inv, DirectInvoiceEvents.negated(DirectInvoiceEvents.deltasOf(inv)), covered);
        return views.view(inv, TenantContext.require());
    }

    @Transactional(readOnly = true)
    public DirectInvoiceView get(UUID id) {
        return views.view(require(id), TenantContext.require());
    }

    @Transactional(readOnly = true)
    public PageResponse<DirectInvoiceSummary> list(UUID salesOrderId, String kind, String ksefStatus, String q,
                                                   Pageable p) {
        UUID company = TenantContext.requireCompanyId();
        StringBuilder where = new StringBuilder(
                " from Invoice i where i.issuerCompanyId = :company and i.kind in :kinds");
        Map<String, Object> params = new HashMap<>();
        params.put("company", company);
        params.put("kinds", kind == null || kind.isBlank() ? directKinds() : List.of(directKind(kind)));
        if (salesOrderId != null) {
            where.append(" and i.salesOrderId = :order");
            params.put("order", salesOrderId);
        }
        if (ksefStatus != null && !ksefStatus.isBlank()) {
            where.append(" and i.ksefStatus = :ksef");
            params.put("ksef", ksefStatus(ksefStatus));
        }
        if (q != null && !q.isBlank()) {
            where.append(" and (lower(i.number) like :q or lower(i.buyerName) like :q)");
            params.put("q", "%" + q.trim().toLowerCase(Locale.ROOT) + "%");
        }
        TypedQuery<Long> count = em.createQuery("select count(i)" + where, Long.class);
        TypedQuery<Invoice> page = em.createQuery("select i" + where + " order by i.issuedAt desc, i.number desc",
                Invoice.class);
        params.forEach((k, v) -> {
            count.setParameter(k, v);
            page.setParameter(k, v);
        });
        long total = count.getSingleResult();
        List<DirectInvoiceSummary> content = page.setFirstResult((int) p.getOffset()).setMaxResults(p.getPageSize())
                .getResultList().stream().map(DirectInvoiceViews::summary).toList();
        return PageResponse.of(content, p.getPageNumber(), p.getPageSize(), total);
    }

    @Transactional(readOnly = true)
    public OrderInvoicing orderInvoicing(UUID salesOrderId) {
        UUID company = TenantContext.requireCompanyId();
        List<DirectInvoiceSummary> list = em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.kind in :kinds order by i.issuedAt, i.number""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", salesOrderId)
                .setParameter("kinds", directKinds())
                .getResultList().stream().map(DirectInvoiceViews::summary).toList();
        List<OrderLineInvoiced> lines = invoiced.byOrderLine(company, salesOrderId).entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
                .map(e -> new OrderLineInvoiced(e.getKey().toString(), e.getValue()))
                .toList();
        AdvanceLedger ledger = ledger(company, salesOrderId);
        boolean covered = ledger.gross().signum() > 0
                && ledger.gross().compareTo(orderGross(inventory.fetch(company, salesOrderId))) >= 0;
        return new OrderInvoicing(salesOrderId.toString(), list, lines, Amounts.str(ledger.gross()),
                Amounts.str(ledger.remainingGross()), covered);
    }

    // ------------------------------------------------------------------------------------------ advances

    /**
     * The order's advances that count (not cancelled, not REJECTED in KSeF) in FIFO order, and what is left of each
     * at each VAT code after the deductions of non-cancelled settlement invoices. Advances have no corrections in
     * this stream; once KOR_ZAL exists, their signed parts are subtracted here.
     */
    record AdvanceLedger(List<Invoice> advances, List<AdvanceRemainder> remainders) {

        BigDecimal gross() {
            return advances.stream().map(Invoice::getGross).reduce(Amounts.ZERO, BigDecimal::add);
        }

        BigDecimal remainingGross() {
            return remainders.stream().map(AdvanceRemainder::gross).reduce(Amounts.ZERO, BigDecimal::add);
        }

        /** Remainders with something left (a remainder exists only while its gross is above zero). */
        List<AdvanceRemainder> open() {
            return remainders;
        }

        Invoice advance(UUID id) {
            return advances.stream().filter(a -> a.getId().equals(id)).findFirst().orElseThrow();
        }
    }

    private AdvanceLedger ledger(UUID company, UUID salesOrderId) {
        List<Invoice> list = em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.kind = :kind and i.status <> :cancelled and i.ksefStatus <> :rejected
                        order by i.issuedAt, i.number""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", salesOrderId)
                .setParameter("kind", InvoiceKind.ADVANCE)
                .setParameter("cancelled", InvoiceStatus.CANCELLED)
                .setParameter("rejected", KsefStatus.REJECTED)
                .getResultList();
        if (list.isEmpty()) {
            return new AdvanceLedger(list, List.of());
        }
        Map<String, BigDecimal> taken = new HashMap<>();
        for (InvoiceAdvance d : advances.findLiveByAdvanceInvoiceIdIn(list.stream().map(Invoice::getId).toList())) {
            taken.merge(d.getAdvanceInvoiceId() + "/" + d.getVatCode(), d.getGross(), BigDecimal::add);
        }
        // tracked in gross only; a remainder whose gross is used up does not exist
        List<AdvanceRemainder> remainders = new ArrayList<>();
        for (Invoice a : list) {
            for (InvoiceLine l : a.getLines()) {
                BigDecimal left = l.getGross().subtract(taken.getOrDefault(a.getId() + "/" + l.getVatCode(), Amounts.ZERO));
                if (left.signum() > 0) {
                    RatePart p = AdvanceMath.part(l.getVatCode(), left);
                    remainders.add(new AdvanceRemainder(a.getId(), a.getIssuedAt(), l.getVatCode(), p.gross(), p.net(),
                            p.vat()));
                }
            }
        }
        return new AdvanceLedger(list, remainders);
    }

    /** Whether the order's counting advances reach its gross; asks inventory for the total only when there are any. */
    private boolean covered(UUID company, UUID salesOrderId) {
        BigDecimal gross = ledger(company, salesOrderId).gross();
        return gross.signum() > 0 && gross.compareTo(orderGross(inventory.fetch(company, salesOrderId))) >= 0;
    }

    /**
     * The order's gross total as inventory keeps it; the sum of its priced lines when the snapshot has none. Coverage
     * and the advance limit deliberately use this contract price (VAT per line), which may differ by grosze from the
     * invoices' totals (VAT per rate group); spec §11.1 accepts that.
     */
    private static BigDecimal orderGross(InvoiceSource src) {
        if (src.totalGross() != null) {
            return Amounts.scale(src.totalGross());
        }
        return orderGrossByCode(src).values().stream().reduce(Amounts.ZERO, BigDecimal::add);
    }

    /** Gross of the priced order lines per VAT code (the line gross, or its net plus the line's VAT). */
    private static Map<String, BigDecimal> orderGrossByCode(InvoiceSource src) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (InvoiceSource.Line l : src.lines()) {
            if (l.lineNet() == null) {
                continue;
            }
            BigDecimal gross = l.lineGross() != null ? l.lineGross()
                    : l.lineNet().add(DirectInvoiceMath.vatOf(l.lineNet(), l.vatRate()));
            out.merge(l.vatRate(), gross, BigDecimal::add);
        }
        return out;
    }

    /** A positive amount with at most 2 decimals; anything else → 422 {@code INVOICE_ADVANCE_AMOUNT_INVALID}. */
    private static BigDecimal advanceAmount(String raw) {
        try {
            BigDecimal v = new BigDecimal(raw.trim());
            if (v.signum() > 0 && v.stripTrailingZeros().scale() <= 2) {
                return Amounts.scale(v);
            }
        } catch (NumberFormatException | NullPointerException e) {
            // fall through
        }
        throw DirectInvoiceErrors.advanceAmountInvalid("amountGross must be a positive amount with at most 2 decimals");
    }

    // ------------------------------------------------------------------------------------------ helpers

    /** Number, kind, parties and order reference of a new invoice; taken only once every check has passed. */
    private Invoice header(UUID company, InvoiceKind kind, InvoiceSource src, Terms terms) {
        CompanyProfile seller = seller(company);
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber(numbers.next(company, kind.series()));
        inv.setKind(kind);
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setSourceType(InvoiceSourceType.SALES_ORDER);
        inv.setKsefStatus(KsefStatus.NOT_APPLICABLE);
        inv.setIssuerCompanyId(company);
        inv.setIssuerName(seller.getName());
        inv.setIssuerNip(seller.getNip());
        inv.setIssuerAddress(seller.getAddress() == null ? "" : seller.getAddress());
        inv.setIssuerIban(seller.getIban() == null ? "" : seller.getIban());
        inv.setSellerName(seller.getName());
        applyBuyer(inv, src.counterparty());
        inv.setSalesOrderId(src.orderId());
        inv.setSalesOrderNumber(src.number());
        inv.setIssuedAt(clock.instant());
        inv.setPaymentMethod(terms.paymentMethod());
        inv.setSplitPayment(terms.splitPayment());
        return inv;
    }

    /** Payment terms the user chose in the issue dialog. */
    private record Terms(String paymentMethod, boolean splitPayment) {
    }

    private static void dueIn(Invoice inv, InvoiceSource src, LocalDate issueDate) {
        inv.setPaymentTermDays(src.paymentTermDays());
        inv.setDueAt(issueDate.plusDays(src.paymentTermDays()).atStartOfDay(NexlifyTime.ZONE).toInstant());
    }

    /** Lines of the plan; invoice totals with VAT per rate group on the sum of its nets. */
    private static void addPlanned(Invoice inv, List<PlannedLine> plan) {
        for (PlannedLine p : plan) {
            inv.addLine(line(p));
        }
        BigDecimal net = Amounts.ZERO;
        BigDecimal vat = Amounts.ZERO;
        for (RateTotal t : DirectInvoiceMath.totals(plan)) {
            net = net.add(t.net());
            vat = vat.add(t.vat());
        }
        inv.setNet(net);
        inv.setVat(vat);
        inv.setGross(net.add(vat));
    }

    /** A direct invoice the caller's company issued; anything else (another company, a marketplace invoice) → 404. */
    private Invoice require(UUID id) {
        Invoice inv = lookup.require(id.toString());
        if (!inv.getKind().isDirect() || !inv.getIssuerCompanyId().equals(TenantContext.requireCompanyId())) {
            throw new NotFoundException("Invoice " + id);
        }
        return inv;
    }

    /** A line of a product inventory could not describe (no sku / base unit) would print as a nameless line: refuse. */
    private static void requireProducts(InvoiceSource src, List<PlannedLine> plan) {
        for (PlannedLine p : plan) {
            for (InvoiceSource.Line l : src.lines()) {
                if (l.orderLineId().equals(p.orderLineId()) && (l.sku() == null || l.baseUnit() == null)) {
                    throw DirectInvoiceErrors.unavailable("inventory sent order line " + l.lineNo()
                            + " without its product");
                }
            }
        }
    }

    private CompanyProfile seller(UUID company) {
        try {
            return companies.resolve(new CompanyData(company, null, null, null, null));
        } catch (CompanyProfileUnavailableException e) {
            log.warn("No billing profile of company {}: {}", company, e.getMessage());
            throw DirectInvoiceErrors.unavailable("The company's invoice details are unavailable");
        }
    }

    private static void applyBuyer(Invoice inv, InvoiceSource.Counterparty c) {
        inv.setBuyerCounterpartyId(c.id());
        inv.setBuyerName(c.name());
        inv.setBuyerNip(c.nip() == null || c.nip().isBlank() ? null : c.nip());
        inv.setBuyerStreet(c.street());
        inv.setBuyerPostalCode(c.postalCode());
        inv.setBuyerCity(c.city());
        inv.setBuyerCountry(c.country());
        String town = String.join(" ", nonBlank(c.postalCode(), c.city()));
        List<String> parts = nonBlank(c.street(), town);
        inv.setBuyerAddress(parts.isEmpty() ? null : String.join(", ", parts));
    }

    private static List<String> nonBlank(String... values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                out.add(v);
            }
        }
        return out;
    }

    private static InvoiceLine line(PlannedLine p) {
        InvoiceLine l = new InvoiceLine();
        l.setId(UUID.randomUUID());
        l.setSalesOrderLineId(p.orderLineId());
        l.setProductId(p.productId());
        l.setSku(p.sku());
        l.setName(p.name() == null ? (p.sku() == null ? "—" : p.sku()) : p.name());
        l.setQuantity(p.quantity());
        l.setUnit(p.unit() == null ? "szt." : p.unit());
        l.setUnitPriceNet(p.unitPriceNet());
        l.setVatCode(p.vatCode());
        l.setVatRate(DirectInvoiceMath.rateOf(p.vatCode()));
        l.setBaseQuantity(p.baseDelta());
        l.setNet(p.net());
        BigDecimal vat = DirectInvoiceMath.vatOf(p.net(), p.vatCode());
        l.setVat(vat);
        l.setGross(p.net().add(vat));
        return l;
    }

    private static InvoiceKind issuableKind(String kind) {
        if ("PROFORMA".equals(kind)) {
            return InvoiceKind.PROFORMA;
        }
        if ("DIRECT".equals(kind)) {
            return InvoiceKind.DIRECT;
        }
        if ("ADVANCE".equals(kind)) {
            return InvoiceKind.ADVANCE;
        }
        throw DirectInvoiceErrors.kindInvalid(kind);
    }

    private static String paymentMethod(String method) {
        if (method == null || method.isBlank()) {
            return "PRZELEW";
        }
        String m = method.trim().toUpperCase(Locale.ROOT);
        if (!PAYMENT_METHODS.contains(m)) {
            throw DirectInvoiceErrors.paymentMethodInvalid(method);
        }
        return m;
    }

    private static List<InvoiceKind> directKinds() {
        return List.of(InvoiceKind.PROFORMA, InvoiceKind.ADVANCE, InvoiceKind.DIRECT, InvoiceKind.DIRECT_CORRECTION);
    }

    private static InvoiceKind directKind(String raw) {
        try {
            InvoiceKind k = InvoiceKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            if (k.isDirect()) {
                return k;
            }
        } catch (IllegalArgumentException e) {
            // fall through
        }
        throw new BadRequestException("kind must be one of PROFORMA, ADVANCE, DIRECT, DIRECT_CORRECTION");
    }

    private static KsefStatus ksefStatus(String raw) {
        try {
            return KsefStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("ksefStatus must be one of NOT_APPLICABLE, PENDING, SENT, ACCEPTED, REJECTED");
        }
    }
}
