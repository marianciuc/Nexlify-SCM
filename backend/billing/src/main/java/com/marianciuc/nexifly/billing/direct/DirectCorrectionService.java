package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.CorrectionMath.CorrectedLine;
import com.marianciuc.nexifly.billing.direct.CorrectionMath.LineState;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.CorrectionInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.CorrectionLineInput;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.CorrectionProposal;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.DirectInvoiceView;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceDtos.ProposalLine;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceEvents.LineDelta;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.invoice.DocumentNumbers;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceLookup;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;
import com.marianciuc.nexifly.billing.invoice.InvoiceSourceType;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.billing.ksef.KsefSubmissions;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Line-level corrections (DIRECT_CORRECTION, series FK) of VAT, settlement and advance invoices, and the correction
 * proposal after a WZ storno (spec §4.6, plan decision 5).
 *
 * <p>A correction has one row per changed line of the original: {@code corrects_line_id} = the original line,
 * {@code before_*} = the line's current state (after earlier non-cancelled corrections), the row's own quantity, price,
 * code, amounts and {@code base_quantity} = the state after this correction. The correction's totals are the deltas;
 * the original's {@code credited_amount} grows by the correction's signed {@code −gross}. A correction of a ROZ
 * (KOR_ROZ) corrects the delivered value of its lines and leaves its advance deductions untouched (a negative gross is
 * money owed back to the customer). A correction of an advance (KOR_ZAL) changes the advance's amount per VAT code:
 * never below what non-cancelled settlement invoices deducted at that code, never above the order's gross in total,
 * never to another VAT code.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DirectCorrectionService {

    static final Set<String> VAT_CODES = Set.of("23", "8", "5", "0", "ZW", "NP");
    private static final int REASON_MAX = 255;

    private final OrderLock orderLock;
    private final InventoryClient inventory;
    private final InvoicedQuantities invoiced;
    private final AdvanceLedgers ledgers;
    private final DocumentNumbers numbers;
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

    /** Whether the invoice changes what the order's advances amount to (an advance or a correction of one). */
    static boolean movesAdvances(Invoice inv) {
        return inv.getKind() == InvoiceKind.ADVANCE || "KOR_ZAL".equals(inv.getFaKind());
    }

    /**
     * Issues a correction. Locks: the company's money lock first (WS-4 spec §5.12), then the order lock, then the
     * original is re-read; an advance's order snapshot is asked of inventory before both. After the original's
     * {@code credited_amount} changes, settlements are told ({@link InvoiceSettlementPort#payableChanged}), which may
     * release payments LIFO.
     */
    @Transactional
    public DirectInvoiceView correct(UUID id, CorrectionInput in) {
        CurrentUser user = TenantContext.require();
        Invoice original = require(id);
        String reason = reason(in);
        Prefetched<InvoiceSource> order = orderSnapshot(original, original.getKind() == InvoiceKind.ADVANCE
                && original.getSalesOrderId() != null);
        settlement.lockCompany(original.getIssuerCompanyId());
        orderLock.lockFor(original);
        em.refresh(original);
        requireCorrectable(original);
        boolean advance = original.getKind() == InvoiceKind.ADVANCE;
        List<Invoice> earlier = invoices.findByCorrectsInvoiceIdIn(List.of(original.getId()));
        requireEarlierSettledInKsef(earlier);
        Map<UUID, InvoiceLine> current = CorrectionStates.before(original, earlier, null);
        List<InvoiceLine> rows = rows(original, current, in, advance);
        if (rows.isEmpty()) {
            throw DirectInvoiceErrors.correctionEmpty();
        }
        List<RateTotal> totals = CorrectionStates.totals(original, current, rows);
        requireFits(rows, totals);
        if (advance) {
            checkAdvance(original, earlier, totals, order);
        }

        InvoiceSettingsService.Effective basis = exemption(original, current, rows);
        Invoice inv = header(original, reason, basis);
        rows.forEach(inv::addLine);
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
        rateTotals.store(inv.getId(), totals);
        original.setCredited(Amounts.scale(original.getCredited().subtract(inv.getGross())));
        invoices.save(original);
        settlement.payableChanged(original);
        xml.issue(inv, List.of(), null, advance ? order::get : null); // the snapshot asked before the locks
        ksef.enqueueIfApplicable(inv);
        if (advance) {
            events.issued(inv, List.of(), original.getSalesOrderId() != null
                    && ledgers.covered(original.getIssuerCompanyId(), original.getSalesOrderId(),
                    AdvanceLedgers.orderGross(order.get())));
        } else {
            events.issued(inv, deltas(current, rows), false);
        }
        log.info("Correction {} ({}) of invoice {} issued: gross {}", inv.getNumber(), inv.getFaKind(),
                original.getNumber(), inv.getGross());
        return views.view(inv, user);
    }

    /**
     * Checks of a cancel that {@link DirectInvoiceService#cancel} runs under the order lock, before the status changes;
     * returns the line deltas its {@code DirectInvoiceCancelled} carries. An invoice with non-cancelled corrections is
     * refused; a correction only when it is the latest non-cancelled one of its original (it then restores the
     * original's {@code credited_amount}, and for a KOR_ZAL the advance may not end below its deductions nor above
     * the order; for a correction that lowered a VAT or settlement invoice the amount it restores must still be left
     * to invoice). After the original's {@code credited_amount} is restored, settlements are told
     * ({@link InvoiceSettlementPort#payableChanged}). {@code order}: the order snapshot asked before the locks
     * ({@link #orderSnapshot}, needed when {@link #needsOrderOnCancel}).
     */
    List<LineDelta> prepareCancel(Invoice inv, Prefetched<InvoiceSource> order) {
        if (invoices.findByCorrectsInvoiceIdIn(List.of(inv.getId())).stream().anyMatch(CorrectionStates::live)) {
            throw DirectInvoiceErrors.hasCorrections();
        }
        if (inv.getKind() != InvoiceKind.DIRECT_CORRECTION) {
            return DirectInvoiceEvents.negated(DirectInvoiceEvents.deltasOf(inv));
        }
        Invoice original = invoices.findById(inv.getCorrectsInvoiceId()).orElseThrow();
        List<Invoice> siblings = invoices.findByCorrectsInvoiceIdIn(List.of(original.getId()));
        if (!CorrectionStates.latestLive(inv, siblings)) {
            throw DirectInvoiceErrors.cancelNotLatestCorrection();
        }
        Map<UUID, InvoiceLine> before = CorrectionStates.before(original, siblings, inv);
        if (original.getKind() == InvoiceKind.ADVANCE) {
            checkAdvanceRestore(original, before, inv, order);
        } else {
            requireRoomForRestore(original, inv, order);
        }
        original.setCredited(Amounts.scale(original.getCredited().add(inv.getGross())));
        invoices.save(original);
        settlement.payableChanged(original);
        return DirectInvoiceEvents.negated(deltas(before, inv.getLines()));
    }

    /**
     * Whether cancelling {@code inv} reads its order's gross: an advance or a KOR_ZAL (the coverage its event carries),
     * or a correction that lowered its original (the restore must fit the order). Decided from fields that never
     * change, before any lock.
     */
    static boolean needsOrderOnCancel(Invoice inv) {
        return inv.getSalesOrderId() != null && (movesAdvances(inv)
                || (inv.getKind() == InvoiceKind.DIRECT_CORRECTION && inv.getGross().signum() < 0));
    }

    /** The order snapshot of {@code inv}, asked now (before any lock) when {@code needed}; see {@link Prefetched}. */
    Prefetched<InvoiceSource> orderSnapshot(Invoice inv, boolean needed) {
        UUID company = inv.getIssuerCompanyId();
        UUID salesOrder = inv.getSalesOrderId();
        return needed ? Prefetched.ask(() -> inventory.fetch(company, salesOrder))
                : Prefetched.notAsked(() -> inventory.fetch(company, salesOrder));
    }

    @Transactional(readOnly = true)
    public CorrectionProposal proposal(UUID id) {
        Invoice inv = require(id);
        String invoiceId = inv.getId().toString();
        if (inv.getKind() != InvoiceKind.DIRECT || inv.getStatus() == InvoiceStatus.CANCELLED
                || inv.getSalesOrderId() == null) {
            return new CorrectionProposal(invoiceId, false, List.of());
        }
        UUID company = inv.getIssuerCompanyId();
        InvoiceSource src = inventory.fetch(company, inv.getSalesOrderId());
        Map<UUID, Integer> invoicedBase = invoiced.byOrderLine(company, inv.getSalesOrderId());
        Map<UUID, Integer> over = new HashMap<>();
        for (InvoiceSource.Line l : src.lines()) {
            int excess = invoicedBase.getOrDefault(l.orderLineId(), 0) - l.issuedBase();
            if (excess > 0) {
                over.put(l.orderLineId(), excess);
            }
        }
        List<Invoice> directs = em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.kind = :kind and i.status <> :cancelled
                        order by i.number desc, i.issuedAt desc""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", inv.getSalesOrderId())
                .setParameter("kind", InvoiceKind.DIRECT)
                .setParameter("cancelled", InvoiceStatus.CANCELLED)
                .getResultList();
        List<Invoice> corrections = directs.isEmpty() ? List.of()
                : invoices.findByCorrectsInvoiceIdIn(directs.stream().map(Invoice::getId).toList());
        // the excess is taken off the latest invoices first; an invoice that cannot be corrected now (KSeF rejected
        // it, or it is still on its way) keeps its share: it is not proposed, and not passed on to an older invoice
        // (cancelling or re-sending the rejected one is the user's call)
        Map<UUID, Cut> assigned = new HashMap<>();
        Map<UUID, InvoiceLine> ownState = Map.of();
        for (Invoice d : directs) {
            Map<UUID, InvoiceLine> state = CorrectionStates.before(d, corrections, null);
            if (d.getId().equals(inv.getId())) {
                ownState = state;
            }
            boolean correctableNow = d.getKsefStatus() != KsefStatus.REJECTED && d.getKsefStatus() != KsefStatus.PENDING
                    && d.getKsefStatus() != KsefStatus.SENT;
            for (InvoiceLine l : d.getLines()) {
                Integer left = l.getSalesOrderLineId() == null ? null : over.get(l.getSalesOrderLineId());
                int base = baseOf(state.get(l.getId()));
                if (left == null || left <= 0 || base <= 0) {
                    continue;
                }
                Cut cut = cut(l, state.get(l.getId()), left);
                if (cut == null) {
                    continue;
                }
                if (correctableNow) {
                    assigned.put(l.getId(), cut);
                }
                over.put(l.getSalesOrderLineId(), Math.max(0, left - cut.base()));
            }
        }
        boolean changed = false;
        List<ProposalLine> lines = new ArrayList<>();
        for (InvoiceLine l : inv.getLines()) {
            if (l.getSalesOrderLineId() == null || l.getBaseQuantity() == null || l.getBaseQuantity() <= 0) {
                continue;
            }
            InvoiceLine now = ownState.getOrDefault(l.getId(), l);
            Cut cut = assigned.get(l.getId());
            changed |= cut != null;
            BigDecimal proposed = cut == null ? now.getQuantity() : cut.quantity();
            lines.add(new ProposalLine(l.getId().toString(), l.getSalesOrderLineId().toString(),
                    DirectInvoiceViews.qty(now.getQuantity()), DirectInvoiceViews.qty(proposed), now.getUnit()));
        }
        return new CorrectionProposal(invoiceId, changed, lines);
    }

    /** What a proposal takes off one line: {@code base} units, leaving {@code quantity} in the line's unit. */
    record Cut(int base, BigDecimal quantity) {
    }

    /**
     * Takes at least {@code left} base units off a line in its current state {@code now}, so that the proposed
     * quantity can be posted as a correction as it is. A line in base units is cut exactly. Otherwise the cut is
     * rounded UP to whole invoice units, {@code q = current − ceil(left × Q / B)} ({@code Q}, {@code B}: the original
     * line's quantity and base), and then lowered to the largest quantity ≤ q that is whole base units, in closed
     * form: in thousandths {@code Q' = Q × 1000}, {@code q' = q × 1000}, {@code m = Q' / gcd(Q', B)}; q is postable
     * exactly when {@code m | q'}, so the answer is {@code floor(q' / m) × m}. Never below 0; null (line left as it
     * is) when Q or B is not positive.
     */
    static Cut cut(InvoiceLine original, InvoiceLine now, int left) {
        BigDecimal origQty = original.getQuantity();
        Integer origBase = original.getBaseQuantity();
        if (origQty == null || origQty.signum() <= 0 || origBase == null || origBase <= 0) {
            return null;
        }
        int curBase = baseOf(now);
        if (left >= curBase) {
            return new Cut(curBase, BigDecimal.ZERO);
        }
        BigDecimal b = BigDecimal.valueOf(origBase);
        if (origQty.compareTo(b) == 0) {
            return new Cut(left, now.getQuantity().subtract(BigDecimal.valueOf(left)));
        }
        BigDecimal units = BigDecimal.valueOf(left).multiply(origQty).divide(b, 0, RoundingMode.CEILING);
        BigDecimal q = now.getQuantity().subtract(units);
        if (q.signum() <= 0) {
            return new Cut(curBase, BigDecimal.ZERO);
        }
        BigInteger bigQ = origQty.movePointRight(3).setScale(0, RoundingMode.UNNECESSARY).toBigIntegerExact();
        BigInteger bigB = BigInteger.valueOf(origBase);
        BigInteger qp = q.movePointRight(3).setScale(0, RoundingMode.FLOOR).toBigInteger();
        BigInteger m = bigQ.divide(bigQ.gcd(bigB));
        BigInteger qpp = qp.divide(m).multiply(m);
        if (qpp.signum() <= 0) {
            return new Cut(curBase, BigDecimal.ZERO);
        }
        int keptBase = qpp.multiply(bigB).divide(bigQ).intValueExact();
        return new Cut(curBase - keptBase, new BigDecimal(qpp, 3));
    }

    // ------------------------------------------------------------------------------------------ rows

    /** Rows of the changed lines, in the original's line order. */
    private List<InvoiceLine> rows(Invoice original, Map<UUID, InvoiceLine> current, CorrectionInput in,
                                   boolean advance) {
        Map<UUID, LineState> after = new LinkedHashMap<>();
        if (Boolean.TRUE.equals(in.zeroAll())) {
            for (InvoiceLine l : original.getLines()) {
                InvoiceLine now = current.get(l.getId());
                after.put(l.getId(), new LineState(BigDecimal.ZERO, now.getUnitPriceNet(), now.getVatCode(), null));
            }
        } else {
            if (in.lines() == null || in.lines().isEmpty()) {
                throw DirectInvoiceErrors.correctionEmpty();
            }
            for (CorrectionLineInput li : in.lines()) {
                UUID lineId = li == null ? null : li.invoiceLineId();
                if (lineId == null || !current.containsKey(lineId) || after.containsKey(lineId)) {
                    throw DirectInvoiceErrors.lineUnknown(lineId);
                }
                InvoiceLine now = current.get(lineId);
                BigDecimal qty = li.quantity() == null ? now.getQuantity() : quantity(li.quantity(), now.getQuantity());
                BigDecimal price = li.unitPriceNet() == null ? now.getUnitPriceNet() : price(li.unitPriceNet());
                String code = li.vatCode() == null ? now.getVatCode() : vatCode(li.vatCode());
                if (advance && !code.equals(now.getVatCode())) {
                    throw DirectInvoiceErrors.vatCodeInvalid("The VAT code of an advance line cannot change");
                }
                after.put(lineId, new LineState(qty, price, code, null));
            }
        }
        List<InvoiceLine> rows = new ArrayList<>();
        for (InvoiceLine l : original.getLines()) {
            LineState a = after.get(l.getId());
            if (a == null) {
                continue;
            }
            InvoiceLine now = current.get(l.getId());
            CorrectedLine c = CorrectionMath.correct(CorrectionStates.state(now), a);
            if (CorrectionMath.changed(c)) {
                rows.add(row(l, now, c.after()));
            }
        }
        return rows;
    }

    private static InvoiceLine row(InvoiceLine original, InvoiceLine now, LineState after) {
        InvoiceLine r = new InvoiceLine();
        r.setId(UUID.randomUUID());
        r.setCorrectsLineId(original.getId());
        r.setSalesOrderLineId(original.getSalesOrderLineId());
        r.setProductId(original.getProductId());
        r.setSku(original.getSku());
        r.setName(original.getName());
        r.setUnit(now.getUnit());
        r.setQuantity(after.quantity());
        r.setUnitPriceNet(after.unitPriceNet().setScale(4, RoundingMode.HALF_EVEN));
        r.setVatCode(after.vatCode());
        r.setVatRate(DirectInvoiceMath.rateOf(after.vatCode()));
        r.setNet(after.net());
        BigDecimal vat = DirectInvoiceMath.vatOf(after.net(), after.vatCode());
        r.setVat(vat);
        r.setGross(after.net().add(vat));
        r.setBaseQuantity(original.getBaseQuantity() == null ? null : afterBase(original, after.quantity()));
        r.setBeforeQuantity(now.getQuantity());
        r.setBeforeUnitPriceNet(now.getUnitPriceNet());
        r.setBeforeVatCode(now.getVatCode());
        r.setBeforeNet(now.getNet());
        return r;
    }

    /** {@code qty × base / quantity} of the original line; it must come out in whole base units. */
    private static int afterBase(InvoiceLine original, BigDecimal qty) {
        if (original.getQuantity() == null || original.getQuantity().signum() <= 0) {
            throw DirectInvoiceErrors.quantityInvalid("The line has no quantity to correct in base units");
        }
        BigDecimal[] qr = qty.multiply(BigDecimal.valueOf(original.getBaseQuantity()))
                .divideAndRemainder(original.getQuantity());
        if (qr[1].signum() != 0) {
            throw DirectInvoiceErrors.quantityInvalid("Quantity " + qty.stripTrailingZeros().toPlainString() + " "
                    + original.getUnit() + " is not a whole number of base units");
        }
        return qr[0].intValueExact();
    }

    /** Signed base deltas (state of the rows − state before them) of the rows that name an order line. */
    private static List<LineDelta> deltas(Map<UUID, InvoiceLine> before, List<InvoiceLine> rows) {
        List<LineDelta> out = new ArrayList<>();
        for (InvoiceLine r : rows) {
            InvoiceLine b = before.get(r.getCorrectsLineId());
            if (r.getSalesOrderLineId() == null || r.getBaseQuantity() == null || b == null) {
                continue;
            }
            int delta = r.getBaseQuantity() - baseOf(b);
            if (delta != 0) {
                out.add(new LineDelta(r.getSalesOrderLineId(), delta));
            }
        }
        return out;
    }

    private static int baseOf(InvoiceLine l) {
        return l == null || l.getBaseQuantity() == null ? 0 : l.getBaseQuantity();
    }

    /** Line amounts and the correction's totals must fit their {@code NUMERIC(15,2)} columns. */
    private static void requireFits(List<InvoiceLine> rows, List<RateTotal> totals) {
        BigDecimal net = Amounts.ZERO;
        BigDecimal gross = Amounts.ZERO;
        for (RateTotal t : totals) {
            net = net.add(t.net());
            gross = gross.add(t.gross());
        }
        boolean fits = RequestDecimals.fits(net) && RequestDecimals.fits(gross);
        for (InvoiceLine r : rows) {
            fits &= RequestDecimals.fits(r.getNet()) && RequestDecimals.fits(r.getGross());
        }
        if (!fits) {
            throw DirectInvoiceErrors.quantityInvalid("The corrected amounts exceed "
                    + RequestDecimals.MAX_AMOUNT.toPlainString());
        }
    }

    // ------------------------------------------------------------------------------------------ advances

    /** A KOR_ZAL: never below the deductions at a code, never above the order's gross in total. */
    private void checkAdvance(Invoice advance, List<Invoice> earlier, List<RateTotal> totals,
                              Prefetched<InvoiceSource> order) {
        Map<String, BigDecimal> now = AdvanceLedgers.currentGross(advance, earlier);
        Map<String, BigDecimal> deducted = ledgers.deducted(advance.getId());
        BigDecimal change = Amounts.ZERO;
        for (RateTotal t : totals) {
            BigDecimal after = now.getOrDefault(t.vatCode(), Amounts.ZERO).add(t.gross());
            BigDecimal taken = deducted.getOrDefault(t.vatCode(), Amounts.ZERO);
            if (after.compareTo(taken) < 0) {
                throw DirectInvoiceErrors.notCorrectable("Settlement invoices already deducted " + Amounts.str(taken)
                        + " from this advance at " + t.vatCode() + " %; the correction would leave "
                        + Amounts.str(after));
            }
            change = change.add(t.gross());
        }
        requireWithinOrder(advance, change, order);
    }

    private void checkAdvanceRestore(Invoice advance, Map<UUID, InvoiceLine> before, Invoice correction,
                                     Prefetched<InvoiceSource> order) {
        Map<String, BigDecimal> restored = new HashMap<>();
        advance.getLines().forEach(l -> restored.merge(l.getVatCode(), Amounts.scale(before.get(l.getId()).getGross()),
                BigDecimal::add));
        ledgers.deducted(advance.getId()).forEach((code, taken) -> {
            if (restored.getOrDefault(code, Amounts.ZERO).compareTo(taken) < 0) {
                throw DirectInvoiceErrors.cancelBelowDeducted(code, Amounts.str(taken));
            }
        });
        requireWithinOrder(advance, correction.getGross().negate(), order);
    }

    /**
     * Cancelling a correction that lowered a VAT or settlement invoice invoices its amount again; refused when that is
     * more than is left to invoice with the correction still in place ({@link AdvanceLedgers#leftForAdvances}), i.e.
     * when advances took the room it freed (review follow-up N1). Runs under the order lock of the cancel.
     */
    private void requireRoomForRestore(Invoice original, Invoice correction, Prefetched<InvoiceSource> snapshot) {
        BigDecimal raise = correction.getGross().negate();
        if (raise.signum() <= 0 || original.getKind() != InvoiceKind.DIRECT || original.getSalesOrderId() == null) {
            return;
        }
        UUID company = original.getIssuerCompanyId();
        UUID order = original.getSalesOrderId();
        AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(company, order);
        BigDecimal orderGross = AdvanceLedgers.orderGross(snapshot.get());
        BigDecimal invoiced = ledgers.invoicedOutsideAdvances(company, order);
        BigDecimal left = AdvanceLedgers.leftForAdvances(orderGross, invoiced, ledger);
        if (raise.compareTo(left) > 0) {
            throw DirectInvoiceErrors.correctionCancelExceedsLeft(correction.getNumber(), Amounts.str(raise),
                    Amounts.str(left.max(Amounts.ZERO)), Amounts.str(orderGross), Amounts.str(invoiced),
                    Amounts.str(ledger.gross()));
        }
    }

    /**
     * Raising a counting advance by {@code change} (a KOR_ZAL, or cancelling one that lowered it) may not take it above
     * what is still to be invoiced on the order: its gross minus what VAT and settlement invoices invoiced beyond the
     * advances minus the counting advances ({@link AdvanceLedgers#leftForAdvances}).
     */
    private void requireWithinOrder(Invoice advance, BigDecimal change, Prefetched<InvoiceSource> order) {
        if (change.signum() <= 0 || advance.getSalesOrderId() == null || advance.getStatus() == InvoiceStatus.CANCELLED
                || advance.getKsefStatus() == KsefStatus.REJECTED) {
            return;
        }
        AdvanceLedgers.AdvanceLedger ledger = ledgers.ledger(advance.getIssuerCompanyId(), advance.getSalesOrderId());
        BigDecimal existing = ledger.gross();
        BigDecimal orderGross = AdvanceLedgers.orderGross(order.get());
        if (existing.add(change).compareTo(orderGross) > 0) {
            throw DirectInvoiceErrors.advanceExceedsOrder(Amounts.str(existing), Amounts.str(change),
                    Amounts.str(orderGross));
        }
        BigDecimal invoiced = ledgers.invoicedOutsideAdvances(advance.getIssuerCompanyId(), advance.getSalesOrderId());
        BigDecimal left = AdvanceLedgers.leftForAdvances(orderGross, invoiced, ledger);
        if (change.compareTo(left) > 0) {
            throw DirectInvoiceErrors.advanceExceedsLeft(Amounts.str(change), Amounts.str(left.max(Amounts.ZERO)),
                    Amounts.str(orderGross), Amounts.str(invoiced), Amounts.str(existing));
        }
    }

    // ------------------------------------------------------------------------------------------ helpers

    /**
     * Null (the correction keeps the original's stored basis) when the original has one. Otherwise the company's
     * current basis when the state after this correction has a ZW line with a net (it must exist: 422 before any
     * number is taken), else null.
     */
    private InvoiceSettingsService.Effective exemption(Invoice original, Map<UUID, InvoiceLine> current,
                                                       List<InvoiceLine> rows) {
        if (original.getExemptionBasisKind() != null) {
            return null; // the correction shows the basis of the invoice it corrects, whatever the settings say now
        }
        Map<UUID, InvoiceLine> after = new HashMap<>(current);
        rows.forEach(r -> after.put(r.getCorrectsLineId(), r));
        boolean zw = after.values().stream()
                .anyMatch(l -> "ZW".equals(l.getVatCode()) && l.getNet() != null && l.getNet().signum() != 0);
        if (!zw) {
            return null;
        }
        InvoiceSettingsService.Effective effective = settings.effective(original.getIssuerCompanyId());
        if (!effective.hasExemption()) {
            throw DirectInvoiceErrors.exemptionReasonMissing();
        }
        return effective;
    }

    private Invoice header(Invoice o, String reason, InvoiceSettingsService.Effective basis) {
        // the parties are the original's; checked again so that old data is reported field by field, not by the XSD
        InvoiceParties.checkSeller(o.getIssuerName(), o.getIssuerNip(), o.getIssuerStreet(), o.getIssuerAddress(),
                o.getIssuerCountry());
        InvoiceParties.checkBuyer(o.getBuyerName(), o.getBuyerNip(), o.getBuyerCountry());
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber(numbers.next(o.getIssuerCompanyId(), InvoiceKind.DIRECT_CORRECTION.series()));
        inv.setKind(InvoiceKind.DIRECT_CORRECTION);
        inv.setFaKind(switch (o.getFaKind() == null ? "" : o.getFaKind()) {
            case "ROZ" -> "KOR_ROZ";
            case "ZAL" -> "KOR_ZAL";
            default -> "KOR";
        });
        inv.setStatus(InvoiceStatus.ISSUED);
        inv.setSourceType(InvoiceSourceType.SALES_ORDER);
        inv.setKsefStatus(KsefStatus.NOT_APPLICABLE);
        inv.setCorrectsInvoiceId(o.getId());
        inv.setReason(reason);
        inv.setIssuerCompanyId(o.getIssuerCompanyId());
        inv.setIssuerName(o.getIssuerName());
        inv.setIssuerNip(o.getIssuerNip());
        inv.setIssuerAddress(o.getIssuerAddress());
        inv.setIssuerIban(o.getIssuerIban());
        inv.setIssuerStreet(o.getIssuerStreet());
        inv.setIssuerPostalCode(o.getIssuerPostalCode());
        inv.setIssuerCity(o.getIssuerCity());
        inv.setIssuerCountry(o.getIssuerCountry());
        inv.setSellerName(o.getSellerName());
        inv.setBuyerCompanyId(o.getBuyerCompanyId());
        inv.setBuyerCounterpartyId(o.getBuyerCounterpartyId());
        inv.setBuyerName(o.getBuyerName());
        inv.setBuyerNip(o.getBuyerNip());
        inv.setBuyerAddress(o.getBuyerAddress());
        inv.setBuyerStreet(o.getBuyerStreet());
        inv.setBuyerPostalCode(o.getBuyerPostalCode());
        inv.setBuyerCity(o.getBuyerCity());
        inv.setBuyerCountry(o.getBuyerCountry());
        inv.setSalesOrderId(o.getSalesOrderId());
        inv.setSalesOrderNumber(o.getSalesOrderNumber());
        inv.setIssuedAt(clock.instant());
        inv.setSaleDate(o.getSaleDate());
        inv.setSaleDateFrom(o.getSaleDateFrom());
        inv.setAdvancePaidAt(o.getAdvancePaidAt());
        inv.setPaymentMethod(o.getPaymentMethod());
        inv.setSplitPayment(o.isSplitPayment());
        inv.setPaymentTermDays(o.getPaymentTermDays());
        inv.setExemptionBasisKind(basis == null ? o.getExemptionBasisKind() : basis.exemptionKind());
        inv.setExemptionBasisText(basis == null ? o.getExemptionBasisText() : basis.exemptionText());
        return inv;
    }

    private static void requireCorrectable(Invoice o) {
        if (o.getKind() == InvoiceKind.PROFORMA) {
            throw DirectInvoiceErrors.notCorrectable("A pro forma is not an invoice and cannot be corrected");
        }
        if (o.getKind() == InvoiceKind.DIRECT_CORRECTION) {
            throw DirectInvoiceErrors.notCorrectable("A correction cannot be corrected; correct the original invoice again");
        }
        if (o.getStatus() == InvoiceStatus.CANCELLED) {
            throw DirectInvoiceErrors.notCorrectable("A cancelled invoice cannot be corrected");
        }
        if (o.getKsefStatus() == KsefStatus.REJECTED) {
            throw DirectInvoiceErrors.notCorrectable("KSeF rejected this invoice; it cannot be corrected");
        }
        if (o.getKsefStatus() == KsefStatus.PENDING || o.getKsefStatus() == KsefStatus.SENT) {
            throw DirectInvoiceErrors.ksefInProgressOriginal(o.getNumber());
        }
    }

    /**
     * A new correction is built on the state after the earlier ones (review F2): while a live correction of the same
     * original is on its way to KSeF (PENDING, SENT) → 409 {@code INVOICE_KSEF_IN_PROGRESS}; while KSeF rejected one
     * → 409 {@code INVOICE_KSEF_UNRESOLVED} (send it again or cancel it — a rejected latest correction stays both
     * retryable and cancellable).
     */
    private static void requireEarlierSettledInKsef(List<Invoice> earlier) {
        earlier.stream().filter(DirectInvoiceViews::unsettledInKsef).min(CorrectionStates.ISSUE_ORDER).ifPresent(c -> {
            throw c.getKsefStatus() == KsefStatus.REJECTED ? DirectInvoiceErrors.correctionRejected(c.getNumber())
                    : DirectInvoiceErrors.ksefInProgressCorrection(c.getNumber());
        });
    }

    private static String reason(CorrectionInput in) {
        String r = in == null || in.reason() == null ? "" : in.reason().trim();
        if (r.isEmpty()) {
            throw DirectInvoiceErrors.reasonRequired();
        }
        if (r.length() > REASON_MAX) {
            throw DirectInvoiceErrors.reasonTooLong(REASON_MAX);
        }
        return r;
    }

    private static BigDecimal quantity(String raw, BigDecimal now) {
        BigDecimal q = RequestDecimals.parse(raw, RequestDecimals.QUANTITY, () -> DirectInvoiceErrors.quantityInvalid(
                "quantity must be a plain number ≥ 0 with at most 3 decimals"));
        if (q.compareTo(now) > 0) {
            throw DirectInvoiceErrors.quantityInvalid("quantity " + raw.trim() + " is above the current "
                    + DirectInvoiceViews.qty(now));
        }
        return q;
    }

    private static BigDecimal price(String raw) {
        return RequestDecimals.parse(raw, RequestDecimals.UNIT_PRICE, () -> new BadRequestException(
                "unitPriceNet must be a plain non-negative amount with at most 11 digits and 4 decimals"));
    }

    private static String vatCode(String raw) {
        String c = raw.trim().toUpperCase(Locale.ROOT);
        if (!VAT_CODES.contains(c)) {
            throw DirectInvoiceErrors.vatCodeInvalid("VAT code " + raw + " is not one of 23, 8, 5, 0, ZW, NP");
        }
        return c;
    }

    /** A direct invoice the caller's company issued; anything else → 404. */
    private Invoice require(UUID id) {
        Invoice inv = lookup.require(id.toString());
        if (!inv.getKind().isDirect() || !inv.getIssuerCompanyId().equals(TenantContext.requireCompanyId())) {
            throw new NotFoundException("Invoice " + id);
        }
        return inv;
    }
}
