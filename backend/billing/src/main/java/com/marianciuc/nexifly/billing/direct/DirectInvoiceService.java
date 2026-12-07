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
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.AdvancePaymentInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceSummary;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.IssueInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.OrderInvoicing;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.OrderLineInvoiced;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.XmlDocument;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.PlannedLine;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.SaleDates;
import com.marianciuc.nexifly.billing.invoice.AdvancePaymentRequest;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceLookup;
import com.marianciuc.nexifly.billing.invoice.InvoicePaymentStatus;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceSourceType;
import com.marianciuc.nexifly.billing.invoice.InvoiceStateMachine;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissions;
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
 * Issuing is one transaction: inventory snapshot and seller profile (asked before any lock: no HTTP call under the
 * company lock, WS-4 plan decision 3) → company lock → order lock → plan → number → save. Inventory down → 503 before
 * any lock or number is taken. Never uses {@code InvoiceCalculator}/{@code InvoiceFactory}
 * (the marketplace path stays unchanged) and never publishes {@code InvoiceIssued}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DirectInvoiceService {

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
    private final AdvanceLedgers ledgers;
    private final DirectCorrectionService corrections;
    private final DocumentNumbers numbers;
    private final CompanyDirectory companies;
    private final InvoiceSettingsService settings;
    private final InvoiceRateTotals rateTotals;
    private final InvoiceRepository invoices;
    private final InvoiceLookup lookup;
    private final DirectInvoiceViews views;
    private final DirectInvoiceEvents events;
    private final InvoiceXmlDocuments xml;
    private final KsefSubmissions ksef;
    private final InvoiceSettlementPort settlement;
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
        AdvancePaymentRequest payment = advancePayment(kind, in);
        String explicitMethod = paymentMethod(in.paymentMethod());
        LocalDate issueDate = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        BigDecimal advanceGross = kind == InvoiceKind.ADVANCE ? advanceAmount(in.amountGross()) : null;
        if (kind == InvoiceKind.ADVANCE && payment == null && (in.paidAt() == null || in.paidAt().isAfter(issueDate))) {
            throw DirectInvoiceErrors.advanceAmountInvalid("paidAt is required and must not be after today");
        }

        // other services first: nothing may wait for HTTP while the company's money lock is held
        InvoiceSource src = inventory.fetch(company, in.salesOrderId());
        Prefetched<CompanyProfile> seller = Prefetched.ask(() -> seller(company));
        settlement.lockCompany(company);
        orderLock.lock(in.salesOrderId());
        if (src.counterparty() == null || src.counterparty().id() == null) {
            throw DirectInvoiceErrors.unavailable("inventory sent the order without its counterparty");
        }
        InvoiceSettingsService.Effective effective = settings.effective(company);
        Terms terms = new Terms(explicitMethod != null ? explicitMethod : effective.paymentMethod(),
                Boolean.TRUE.equals(in.splitPayment()), effective, seller);
        Invoice inv = switch (kind) {
            case ADVANCE -> advance(company, src, terms, explicitMethod, advanceGross, in.paidAt(), payment);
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
        Invoice inv = header(company, InvoiceKind.PROFORMA, src, terms, hasZw(plan));
        inv.setSaleDate(issueDate);
        dueIn(inv, src, issueDate);
        addPlanned(inv, plan);
        invoices.save(inv);
        rateTotals.store(inv.getId(), DirectInvoiceMath.totals(plan));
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
        requireAdvancesSettledInKsef(company, src.orderId());
        AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(company, src.orderId());
        if (ledger.gross().signum() > 0 && ledger.gross().compareTo(AdvanceLedgers.orderGross(src)) >= 0) {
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
        Invoice inv = header(company, InvoiceKind.DIRECT, src, terms, hasZw(plan));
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
        // the full delivered value per rate; the header above keeps what is due after the deductions
        rateTotals.store(inv.getId(), DirectInvoiceMath.totals(plan));
        List<InvoiceAdvance> deducted = new ArrayList<>();
        for (Deduction d : settlement.deductions()) {
            InvoiceAdvance row = new InvoiceAdvance();
            row.setId(UUID.randomUUID());
            row.setInvoiceId(inv.getId());
            row.setAdvanceInvoiceId(d.advanceInvoiceId());
            row.setVatCode(d.vatCode());
            row.setGross(d.gross());
            row.setNet(d.net());
            row.setVat(d.vat());
            deducted.add(advances.save(row));
        }
        xml.issue(inv, deducted, src);
        ksef.enqueueIfApplicable(inv);
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);
        return inv;
    }

    /**
     * Before a VAT or settlement invoice (review F1): an advance of the order that KSeF rejected (the ledger ignores
     * it, so a plain VAT invoice would invoice its amount a second time once it is sent again) → 409
     * {@code INVOICE_KSEF_UNRESOLVED}; a non-cancelled KOR_ZAL of the order that KSeF rejected → the same, and one still
     * on its way (PENDING, SENT) → 409 {@code INVOICE_KSEF_IN_PROGRESS}. The user sends it again or cancels it first.
     */
    private void requireAdvancesSettledInKsef(UUID company, UUID salesOrderId) {
        List<Invoice> open = unsettledAdvanceDocuments(company, salesOrderId);
        requireNoRejectedAdvance(open);
        if (!open.isEmpty()) {
            Invoice c = open.getFirst();
            throw c.getKsefStatus() == KsefStatus.REJECTED ? DirectInvoiceErrors.advanceCorrectionRejected(c.getNumber())
                    : DirectInvoiceErrors.ksefInProgressAdvanceCorrection(c.getNumber());
        }
    }

    /**
     * Before a new advance (review follow-up N2): a non-cancelled advance of the order that KSeF rejected → 409
     * {@code INVOICE_KSEF_UNRESOLVED}. A replacement would take the room the rejected one may need when it is sent
     * again, leaving it neither retryable (above the cap) nor settleable, and every further invoice blocked.
     */
    private static void requireNoRejectedAdvance(List<Invoice> open) {
        for (Invoice i : open) {
            if (i.getKind() == InvoiceKind.ADVANCE) {
                throw DirectInvoiceErrors.advanceRejected(i.getNumber());
            }
        }
    }

    /** Non-cancelled REJECTED advances and non-cancelled KOR_ZAL not yet accepted (PENDING, SENT, REJECTED) of the order. */
    private List<Invoice> unsettledAdvanceDocuments(UUID company, UUID salesOrderId) {
        return em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.status <> :cancelled and ((i.kind = :advance and i.ksefStatus = :rejected)
                            or (i.kind = :correction and i.faKind = 'KOR_ZAL' and i.ksefStatus in :unsettled))
                        order by i.number""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", salesOrderId)
                .setParameter("cancelled", InvoiceStatus.CANCELLED)
                .setParameter("advance", InvoiceKind.ADVANCE)
                .setParameter("rejected", KsefStatus.REJECTED)
                .setParameter("correction", InvoiceKind.DIRECT_CORRECTION)
                .setParameter("unsettled", List.of(KsefStatus.PENDING, KsefStatus.SENT, KsefStatus.REJECTED))
                .getResultList();
    }

    /**
     * Advance invoice (ZAL): the amount split over the order's VAT codes, one line per code. Refused while an advance
     * of the order is REJECTED in KSeF and not cancelled (409 {@code INVOICE_KSEF_UNRESOLVED}). An advance may not exceed
     * what is still to be invoiced: the order's gross minus what VAT and settlement invoices invoiced beyond the
     * advances minus the counting advances ({@link AdvanceLedgers#leftForAdvances}); the event carries whether the
     * advances now cover the order.
     *
     * <p>With a {@code payment} (WS-4 §5.8.1) settlements check it and give its date (the ZAL's payment and sale date)
     * after the WS-3 checks and before the number; once the ZAL is saved its whole gross is allocated from that payment
     * (a new one is registered first), then the FA(3) document, KSeF and the event follow. A refusal rolls back all.
     */
    private Invoice advance(UUID company, InvoiceSource src, Terms terms, String explicitMethod, BigDecimal amount,
                            LocalDate requestedPaidAt, AdvancePaymentRequest payment) {
        if (!ADVANCE_STATUSES.contains(src.status())) {
            throw DirectInvoiceErrors.orderStatusInvalid(InvoiceKind.ADVANCE.name(), src.status());
        }
        for (InvoiceSource.Line l : src.lines()) {
            if (l.lineNet() == null) {
                throw DirectInvoiceErrors.priceMissing(l.lineNo());
            }
        }
        requireNoRejectedAdvance(unsettledAdvanceDocuments(company, src.orderId()));
        BigDecimal orderGross = AdvanceLedgers.orderGross(src);
        AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(company, src.orderId());
        BigDecimal existing = ledger.gross();
        BigDecimal after = existing.add(amount);
        List<RatePart> parts = AdvanceMath.split(amount, AdvanceLedgers.orderGrossByCode(src));
        if (parts.isEmpty() || orderGross.signum() <= 0) {
            throw DirectInvoiceErrors.orderWithoutValue();
        }
        // what VAT and settlement invoices already invoiced beyond the advances is not to be paid in advance again
        BigDecimal invoiced = ledgers.invoicedOutsideAdvances(company, src.orderId());
        BigDecimal left = AdvanceLedgers.leftForAdvances(orderGross, invoiced, ledger);
        if (amount.compareTo(left) > 0) {
            throw DirectInvoiceErrors.advanceExceedsLeft(Amounts.str(amount), Amounts.str(left.max(Amounts.ZERO)),
                    Amounts.str(orderGross), Amounts.str(invoiced), Amounts.str(existing));
        }
        LocalDate paidAt = requestedPaidAt;
        if (payment != null) {
            AdvancePaymentRequest.Resolved resolved = settlement.resolveAdvancePayment(company,
                    src.counterparty().id(), amount, payment, requestedPaidAt);
            paidAt = resolved.paidAt();
            terms = terms.paidWith(invoiceMethodOf(resolved.method(), explicitMethod));
        }
        Invoice inv = header(company, InvoiceKind.ADVANCE, src, terms,
                parts.stream().anyMatch(p -> "ZW".equals(p.vatCode())));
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
        rateTotals.store(inv.getId(), parts.stream()
                .map(p -> new RateTotal(p.vatCode(), p.net(), p.vat(), p.gross())).toList());
        if (payment != null) {
            settlement.attachAdvancePayment(inv, payment, orderGross);
        }
        xml.issue(inv, List.of(), src);
        ksef.enqueueIfApplicable(inv);
        events.issued(inv, List.of(), after.compareTo(orderGross) >= 0);
        return inv;
    }

    /**
     * Cancels a direct invoice (spec §11.4, WS-4 §5.8.3). Locks: company money lock → order lock → re-read; the
     * order snapshot it may need is asked before them. A paid invoice may be cancelled: its live allocations are
     * released ({@link InvoiceSettlementPort#beforeCancelled}) before the status changes; cancelling a correction
     * restores its original's payable and lets settlements re-check it.
     */
    @Transactional
    public DirectInvoiceView cancel(UUID id) {
        Invoice inv = require(id);
        Prefetched<InvoiceSource> order = corrections.orderSnapshot(inv, DirectCorrectionService.needsOrderOnCancel(inv));
        settlement.lockCompany(inv.getIssuerCompanyId());
        orderLock.lockFor(inv);
        em.refresh(inv); // a correction or cancel that waited for the lock sees what the other one committed
        if (inv.getKsefStatus() == KsefStatus.PENDING || inv.getKsefStatus() == KsefStatus.SENT) {
            throw DirectInvoiceErrors.ksefInProgressCancel(inv.getNumber());
        }
        if (!DirectInvoiceViews.cancellable(inv)) {
            throw DirectInvoiceErrors.cancelNotAllowed(inv.getKsefStatus().name());
        }
        if (views.deductedByLiveSettlement(inv)) {
            throw DirectInvoiceErrors.advanceDeducted();
        }
        if (views.referencedByLiveSettlement(inv)) {
            throw DirectInvoiceErrors.advanceReferenced();
        }
        List<DirectInvoiceEvents.LineDelta> deltas = corrections.prepareCancel(inv, order);
        settlement.beforeCancelled(inv);
        inv.setStatus(InvoiceStateMachine.transition(inv.getStatus(), InvoiceStatus.CANCELLED));
        invoices.save(inv);
        ksef.cancelled(inv); // a rejected invoice is never sent again; its number is not reused
        // inventory reads the coverage from ADVANCE and KOR_ZAL events; a cancelled ROZ frees its deductions by status
        boolean covered = DirectCorrectionService.movesAdvances(inv) && inv.getSalesOrderId() != null
                && ledgers.covered(inv.getIssuerCompanyId(), inv.getSalesOrderId(),
                AdvanceLedgers.orderGross(order.get()));
        events.cancelled(inv, deltas, covered);
        return views.view(inv, TenantContext.require());
    }

    /**
     * The FA(3) document of an invoice the caller's company issued (another company's or a marketplace invoice → 404;
     * PROFORMA → 404 {@code INVOICE_XML_NOT_AVAILABLE}); built and stored now for an invoice that has none yet. The file
     * name is the invoice number with {@code /} replaced by {@code _}.
     */
    @Transactional
    public XmlDocument xml(UUID id) {
        Invoice inv = require(id);
        byte[] content = xml.xml(inv);
        return new XmlDocument(inv.getNumber().replaceAll("[^A-Za-z0-9.-]", "_") + ".xml", content);
    }

    /**
     * Sends an invoice KSeF rejected again, under its order's lock: the stored FA(3) document and the number stay
     * (409 {@code KSEF_RETRY_NOT_ALLOWED} unless REJECTED and not cancelled; an advance that would now exceed its order
     * → 422 {@code INVOICE_ADVANCE_EXCEEDS_ORDER}).
     */
    @Transactional
    public DirectInvoiceView retryKsef(UUID id) {
        Invoice inv = require(id);
        orderLock.lockFor(inv);
        em.refresh(inv);
        ksef.retry(inv.getId());
        return views.view(inv, TenantContext.require());
    }

    /** The UPO KSeF issued for an invoice of the caller's company; 404 {@code INVOICE_UPO_NOT_AVAILABLE} without one. */
    @Transactional(readOnly = true)
    public XmlDocument upo(UUID id) {
        Invoice inv = require(id);
        return new XmlDocument("UPO_" + inv.getNumber().replaceAll("[^A-Za-z0-9.-]", "_") + ".xml",
                ksef.upo(inv.getId()));
    }

    @Transactional(readOnly = true)
    public DirectInvoiceView get(UUID id) {
        return views.view(require(id), TenantContext.require());
    }

    /**
     * One page of the company's direct invoices, newest first. {@code paymentStatus} (an {@link InvoicePaymentStatus}
     * name; anything else → 400) and {@code overdue = true} (a VAT or settlement invoice with {@code open > 0} whose due
     * day is before today in Warsaw) are conditions of the same one query, evaluated on the stored amounts exactly as
     * {@code InvoiceSettlementState} derives them.
     */
    @Transactional(readOnly = true)
    public PageResponse<DirectInvoiceSummary> list(UUID salesOrderId, String kind, String ksefStatus, String q,
                                                   String paymentStatus, Boolean overdue, Pageable p) {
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
        if (paymentStatus != null && !paymentStatus.isBlank()) {
            where.append(paymentStatusCondition(paymentStatus(paymentStatus)));
            params.put("itemKinds", ITEM_KINDS);
            params.put("cancelled", InvoiceStatus.CANCELLED);
        }
        if (Boolean.TRUE.equals(overdue)) {
            where.append(" and i.kind = :overdueKind and i.status <> :cancelled and " + OPEN + " > 0"
                    + " and i.dueAt < :startOfToday");
            params.put("overdueKind", InvoiceKind.DIRECT);
            params.put("cancelled", InvoiceStatus.CANCELLED);
            params.put("startOfToday", LocalDate.now(clock.withZone(NexlifyTime.ZONE)).atStartOfDay(NexlifyTime.ZONE)
                    .toInstant());
        }
        TypedQuery<Long> count = em.createQuery("select count(i)" + where, Long.class);
        TypedQuery<Invoice> page = em.createQuery("select i" + where + " order by i.issuedAt desc, i.number desc",
                Invoice.class);
        params.forEach((k, v) -> {
            count.setParameter(k, v);
            page.setParameter(k, v);
        });
        long total = count.getSingleResult();
        List<DirectInvoiceSummary> content = views.summaries(page.setFirstResult((int) p.getOffset())
                .setMaxResults(p.getPageSize()).getResultList(), TenantContext.require());
        return PageResponse.of(content, p.getPageNumber(), p.getPageSize(), total);
    }

    @Transactional(readOnly = true)
    public OrderInvoicing orderInvoicing(UUID salesOrderId) {
        UUID company = TenantContext.requireCompanyId();
        List<Invoice> rows = em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.kind in :kinds order by i.issuedAt, i.number""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", salesOrderId)
                .setParameter("kinds", directKinds())
                .getResultList();
        List<DirectInvoiceSummary> list = views.summaries(rows, TenantContext.require());
        List<OrderLineInvoiced> lines = invoiced.byOrderLine(company, salesOrderId).entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
                .map(e -> new OrderLineInvoiced(e.getKey().toString(), e.getValue()))
                .toList();
        AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(company, salesOrderId);
        boolean covered = ledger.gross().signum() > 0
                && ledger.gross().compareTo(AdvanceLedgers.orderGross(inventory.fetch(company, salesOrderId))) >= 0;
        return new OrderInvoicing(salesOrderId.toString(), list, lines, Amounts.str(ledger.gross()),
                Amounts.str(ledger.remainingGross()), covered);
    }

    // ------------------------------------------------------------------------------------------ advances

    /**
     * The payment an advance rests on, or null when the request names none (WS-3 behaviour). {@code paymentId} or
     * {@code payment} on another kind, or both together → 422 {@code INVOICE_ADVANCE_PAYMENT_INVALID}, before anything is
     * asked or numbered.
     */
    private static AdvancePaymentRequest advancePayment(InvoiceKind kind, IssueInput in) {
        if (in.paymentId() == null && in.payment() == null) {
            return null;
        }
        if (kind != InvoiceKind.ADVANCE) {
            throw AdvancePaymentRequest.invalid("paymentId and payment belong to an advance invoice only");
        }
        if (in.paymentId() != null && in.payment() != null) {
            throw AdvancePaymentRequest.invalid("paymentId and payment exclude each other");
        }
        if (in.paymentId() != null) {
            return new AdvancePaymentRequest(in.paymentId(), null, null, null, null, null);
        }
        AdvancePaymentInput p = in.payment();
        return new AdvancePaymentRequest(null, p.method(), p.date(), p.registerId(), p.bankReference(),
                p.acknowledgedWarnings());
    }

    /** A positive plain decimal ({@link RequestDecimals#AMOUNT}); anything else → 422 {@code INVOICE_ADVANCE_AMOUNT_INVALID}. */
    private static BigDecimal advanceAmount(String raw) {
        BigDecimal v = RequestDecimals.parse(raw, RequestDecimals.AMOUNT, DirectInvoiceService::amountInvalid);
        if (v.signum() <= 0) {
            throw amountInvalid();
        }
        return Amounts.scale(v);
    }

    private static RuntimeException amountInvalid() {
        return DirectInvoiceErrors.advanceAmountInvalid(
                "amountGross must be a positive amount with at most 13 digits and 2 decimals");
    }

    // ------------------------------------------------------------------------------------------ helpers

    /**
     * Number, kind, parties and order reference of a new invoice. The seller's profile and the exemption basis are
     * checked first: the number is taken only once every check has passed. A pro forma needs no exemption basis; any
     * invoice with a ZW line carries the settings' basis when there is one.
     */
    private Invoice header(UUID company, InvoiceKind kind, InvoiceSource src, Terms terms, boolean zwLine) {
        CompanyProfile seller = terms.seller().get();
        if (zwLine && kind != InvoiceKind.PROFORMA && !terms.settings().hasExemption()) {
            throw DirectInvoiceErrors.exemptionReasonMissing();
        }
        if (kind != InvoiceKind.PROFORMA) { // what its FA(3) document needs, field by field, before the number
            InvoiceParties.checkSeller(seller.getName(), seller.getNip(), seller.getStreet(), seller.getAddress(),
                    InvoiceSettingsService.country(seller));
            InvoiceSource.Counterparty c = src.counterparty();
            InvoiceParties.checkBuyer(c.name(), c.nip(), c.country());
        }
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
        inv.setIssuerStreet(seller.getStreet());
        inv.setIssuerPostalCode(seller.getPostalCode());
        inv.setIssuerCity(seller.getCity());
        inv.setIssuerCountry(InvoiceSettingsService.country(seller));
        inv.setSellerName(seller.getName());
        applyBuyer(inv, src.counterparty());
        inv.setSalesOrderId(src.orderId());
        inv.setSalesOrderNumber(src.number());
        inv.setIssuedAt(clock.instant());
        inv.setPaymentMethod(terms.paymentMethod());
        inv.setSplitPayment(terms.splitPayment());
        if (zwLine && terms.settings().hasExemption()) {
            inv.setExemptionBasisKind(terms.settings().exemptionKind());
            inv.setExemptionBasisText(terms.settings().exemptionText());
        }
        return inv;
    }

    /**
     * Payment terms (the issue dialog's, else the company's default), the company's exemption basis and the seller's
     * profile (asked before the locks).
     */
    private record Terms(String paymentMethod, boolean splitPayment, InvoiceSettingsService.Effective settings,
                         Prefetched<CompanyProfile> seller) {

        /** The same terms with the form of payment of the payment an advance rests on (null: unchanged). */
        Terms paidWith(String method) {
            return method == null ? this : new Terms(method, splitPayment, settings, seller);
        }
    }

    /**
     * The form of payment of a ZAL paid by a payment of journal method {@code journalMethod} (review T8 #1): CASH →
     * GOTOWKA, CARD → KARTA, BANK_TRANSFER → PRZELEW, OTHER → none (the explicit or default one stays). An explicit
     * {@code paymentMethod} of the request that contradicts it → 422 {@code INVOICE_ADVANCE_PAYMENT_INVALID}: the FA(3)
     * document must not declare a transfer for money received in cash.
     */
    static String invoiceMethodOf(String journalMethod, String explicitMethod) {
        String method = switch (journalMethod) {
            case "CASH" -> "GOTOWKA";
            case "CARD" -> "KARTA";
            case "BANK_TRANSFER" -> "PRZELEW";
            default -> null;
        };
        if (method != null && explicitMethod != null && !method.equals(explicitMethod)) {
            throw AdvancePaymentRequest.invalid("paymentMethod " + explicitMethod + " contradicts the payment's method "
                    + journalMethod);
        }
        return method;
    }

    private static boolean hasZw(List<PlannedLine> plan) {
        return plan.stream().anyMatch(p -> "ZW".equals(p.vatCode()));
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
        inv.setBuyerCountry(Fa3Mapper.country(c.country()));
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

    /** The requested payment method, normalised; null when the request names none (the company's default applies). */
    private static String paymentMethod(String method) {
        String m = InvoiceSettings.normalizeMethod(method);
        if (m != null && !InvoiceSettings.PAYMENT_METHODS.contains(m)) {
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

    /** Settlement items (spec §5.2): VAT, settlement and advance invoices that are not cancelled. */
    private static final List<InvoiceKind> ITEM_KINDS = List.of(InvoiceKind.DIRECT, InvoiceKind.ADVANCE);
    private static final String ITEM = " and i.kind in :itemKinds and i.status <> :cancelled";
    private static final String PAYABLE = "(i.gross - i.credited)";
    private static final String OPEN = "(i.gross - i.credited - i.settled)";

    /** The JPQL of {@code InvoiceSettlementState.status} = {@code s}, on the stored amounts. */
    static String paymentStatusCondition(InvoicePaymentStatus s) {
        return switch (s) {
            case NOT_APPLICABLE -> " and (i.kind not in :itemKinds or i.status = :cancelled)";
            case PAID -> ITEM + " and " + OPEN + " = 0";
            case UNPAID -> ITEM + " and " + PAYABLE + " > 0 and i.settled = 0";
            case PARTIALLY_PAID -> ITEM + " and " + OPEN + " <> 0 and ((" + PAYABLE + " > 0 and i.settled <> 0) or ("
                    + PAYABLE + " <= 0 and " + OPEN + " > 0))";
            case TO_REFUND -> ITEM + " and " + PAYABLE + " <= 0 and " + OPEN + " < 0";
        };
    }

    private static InvoicePaymentStatus paymentStatus(String raw) {
        for (InvoicePaymentStatus s : InvoicePaymentStatus.values()) {
            if (s.name().equals(raw.trim().toUpperCase(Locale.ROOT))) {
                return s;
            }
        }
        throw new BadRequestException("paymentStatus must be one of NOT_APPLICABLE, UNPAID, PARTIALLY_PAID, PAID, TO_REFUND");
    }

    private static KsefStatus ksefStatus(String raw) {
        try {
            return KsefStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("ksefStatus must be one of NOT_APPLICABLE, PENDING, SENT, ACCEPTED, REJECTED");
        }
    }
}
