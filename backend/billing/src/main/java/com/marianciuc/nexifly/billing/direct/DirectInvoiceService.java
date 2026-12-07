package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * Pro forma and VAT invoices a company issues to its own customer from a sales order (spec §4.2–4.4, §11).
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

    private final OrderLock orderLock;
    private final InventoryClient inventory;
    private final InvoicedQuantities invoiced;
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

        orderLock.lock(in.salesOrderId());
        InvoiceSource src = inventory.fetch(company, in.salesOrderId());
        if (src.counterparty() == null) {
            throw DirectInvoiceErrors.unavailable("inventory sent the order without its counterparty");
        }
        List<PlannedLine> plan;
        if (kind == InvoiceKind.PROFORMA) {
            if (!PROFORMA_STATUSES.contains(src.status())) {
                throw DirectInvoiceErrors.orderStatusInvalid(kind.name(), src.status());
            }
            plan = DirectInvoiceMath.planProforma(src);
        } else {
            if (!DIRECT_STATUSES.contains(src.status())) {
                throw DirectInvoiceErrors.orderStatusInvalid(kind.name(), src.status());
            }
            plan = DirectInvoiceMath.planDirect(src, invoiced.byOrderLine(company, src.orderId()));
        }
        if (plan.isEmpty()) {
            throw DirectInvoiceErrors.nothingToInvoice();
        }
        requireProducts(src, plan);

        CompanyProfile seller = seller(company);
        LocalDate issueDate = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        SaleDates sale = kind == InvoiceKind.PROFORMA ? new SaleDates(null, issueDate)
                : DirectInvoiceMath.saleDates(src.issues(), DirectInvoiceMath.ranges(plan));

        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber(numbers.next(company, kind.series()));
        inv.setKind(kind);
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setSourceType(InvoiceSourceType.SALES_ORDER);
        inv.setFaKind(kind == InvoiceKind.DIRECT ? "VAT" : null);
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
        inv.setSaleDate(sale.to() != null ? sale.to() : issueDate);
        inv.setSaleDateFrom(sale.from());
        inv.setPaymentTermDays(src.paymentTermDays());
        inv.setDueAt(issueDate.plusDays(src.paymentTermDays()).atStartOfDay(NexlifyTime.ZONE).toInstant());
        inv.setPaymentMethod(paymentMethod);
        inv.setSplitPayment(Boolean.TRUE.equals(in.splitPayment()));
        for (PlannedLine p : plan) {
            inv.addLine(line(p));
        }
        List<RateTotal> totals = DirectInvoiceMath.totals(plan);
        BigDecimal net = Amounts.ZERO;
        BigDecimal vat = Amounts.ZERO;
        for (RateTotal t : totals) {
            net = net.add(t.net());
            vat = vat.add(t.vat());
        }
        inv.setNet(net);
        inv.setVat(vat);
        inv.setGross(net.add(vat));
        invoices.save(inv);
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);
        log.info("Direct invoice {} ({}) issued for sales order {} of company {}", inv.getNumber(), kind,
                src.orderId(), company);
        return views.view(inv, user);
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
        inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.CANCELLED));
        invoices.save(inv);
        // false for PROFORMA/DIRECT; Task 6 computes the coverage for ADVANCE
        events.cancelled(inv, DirectInvoiceEvents.negated(DirectInvoiceEvents.deltasOf(inv)), false);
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
        return new OrderInvoicing(salesOrderId.toString(), list, lines, Amounts.str(Amounts.ZERO),
                Amounts.str(Amounts.ZERO), false);
    }

    // ------------------------------------------------------------------------------------------ helpers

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
