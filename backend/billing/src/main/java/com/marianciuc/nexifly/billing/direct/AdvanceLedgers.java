package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.AdvanceRemainder;
import com.marianciuc.nexifly.billing.direct.AdvanceMath.RatePart;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The advances of a sales order that count (ADVANCE, not cancelled, not REJECTED in KSeF), each at its amount after
 * its non-cancelled corrections (KOR_ZAL), and what is left of each per VAT code after the deductions of
 * non-cancelled settlement invoices. Tracked in gross only; net/VAT where shown are {@code AdvanceMath.part}.
 *
 * <p>A KOR_ZAL counts while it is not cancelled, whatever its KSeF status: a REJECTED one still changes the advance
 * here. Nothing can be built on it meanwhile — no VAT or settlement invoice of the order and no further correction of
 * the advance until it is sent again (it then counts as it did) or cancelled (it then stops counting).
 */
@Component
@RequiredArgsConstructor
public class AdvanceLedgers {

    private final EntityManager em;
    private final InvoiceRepository invoices;
    private final InvoiceAdvanceRepository advances;
    private final InventoryClient inventory;
    private final InvoiceRateTotals rateTotals;

    /**
     * @param grossByAdvance current gross per VAT code of each counting advance (after its KOR_ZAL)
     * @param remainders     what is left of each advance per code; a remainder exists only while its gross is above zero
     */
    record AdvanceLedger(List<Invoice> advances, Map<UUID, Map<String, BigDecimal>> grossByAdvance,
                         List<AdvanceRemainder> remainders) {

        BigDecimal gross() {
            return grossByAdvance.values().stream().flatMap(m -> m.values().stream())
                    .reduce(Amounts.ZERO, BigDecimal::add);
        }

        BigDecimal remainingGross() {
            return remainders.stream().map(AdvanceRemainder::gross).reduce(Amounts.ZERO, BigDecimal::add);
        }

        List<AdvanceRemainder> open() {
            return remainders;
        }

        Invoice advance(UUID id) {
            return advances.stream().filter(a -> a.getId().equals(id)).findFirst().orElseThrow();
        }
    }

    AdvanceLedger ledger(UUID company, UUID salesOrderId) {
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
            return new AdvanceLedger(list, Map.of(), List.of());
        }
        List<UUID> ids = list.stream().map(Invoice::getId).toList();
        Map<String, BigDecimal> taken = new HashMap<>();
        for (InvoiceAdvance d : advances.findLiveByAdvanceInvoiceIdIn(ids)) {
            taken.merge(d.getAdvanceInvoiceId() + "/" + d.getVatCode(), d.getGross(), BigDecimal::add);
        }
        List<Invoice> corrections = invoices.findByCorrectsInvoiceIdIn(ids);
        Map<UUID, Map<String, BigDecimal>> grossByAdvance = new LinkedHashMap<>();
        List<AdvanceRemainder> remainders = new ArrayList<>();
        for (Invoice a : list) {
            Map<String, BigDecimal> current = currentGross(a, corrections);
            grossByAdvance.put(a.getId(), current);
            current.forEach((code, gross) -> {
                BigDecimal left = gross.subtract(taken.getOrDefault(a.getId() + "/" + code, Amounts.ZERO));
                if (left.signum() > 0) {
                    RatePart p = AdvanceMath.part(code, left);
                    remainders.add(new AdvanceRemainder(a.getId(), a.getIssuedAt(), code, p.gross(), p.net(), p.vat()));
                }
            });
        }
        return new AdvanceLedger(list, grossByAdvance, remainders);
    }

    /** Gross per VAT code of one advance after its non-cancelled corrections ({@code corrections} may hold others). */
    static Map<String, BigDecimal> currentGross(Invoice advance, List<Invoice> corrections) {
        Map<UUID, InvoiceLine> state = CorrectionStates.before(advance, corrections, null);
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        for (InvoiceLine l : advance.getLines()) {
            out.merge(l.getVatCode(), Amounts.scale(state.get(l.getId()).getGross()), BigDecimal::add);
        }
        return out;
    }

    /** Gross per VAT code that non-cancelled settlement invoices deducted from one advance. */
    Map<String, BigDecimal> deducted(UUID advanceInvoiceId) {
        Map<String, BigDecimal> out = new HashMap<>();
        advances.findLiveByAdvanceInvoiceIdIn(List.of(advanceInvoiceId))
                .forEach(d -> out.merge(d.getVatCode(), d.getGross(), BigDecimal::add));
        return out;
    }

    /**
     * Gross of the order that its non-cancelled DIRECT invoices (VAT and ROZ) invoiced outside its advances: per invoice
     * its full delivered value (the stored {@code invoice_rate_totals}; for an invoice issued before V3 its header,
     * which is what was due, plus its deductions) as its non-cancelled corrections left it, minus the gross it deducted
     * from advances ({@code invoice_advances}). Read under the order lock by the caller.
     */
    BigDecimal invoicedOutsideAdvances(UUID company, UUID salesOrderId) {
        List<Invoice> directs = em.createQuery("""
                        select i from Invoice i where i.issuerCompanyId = :company and i.salesOrderId = :order
                        and i.kind = :kind and i.status <> :cancelled""", Invoice.class)
                .setParameter("company", company)
                .setParameter("order", salesOrderId)
                .setParameter("kind", InvoiceKind.DIRECT)
                .setParameter("cancelled", InvoiceStatus.CANCELLED)
                .getResultList();
        if (directs.isEmpty()) {
            return Amounts.ZERO;
        }
        List<UUID> ids = directs.stream().map(Invoice::getId).toList();
        Map<UUID, BigDecimal> deducted = new HashMap<>();
        advances.findByInvoiceIdIn(ids).forEach(d -> deducted.merge(d.getInvoiceId(), d.getGross(), BigDecimal::add));
        Map<UUID, BigDecimal> corrected = new HashMap<>();
        invoices.findByCorrectsInvoiceIdIn(ids).stream().filter(CorrectionStates::live)
                .forEach(c -> corrected.merge(c.getCorrectsInvoiceId(), c.getGross(), BigDecimal::add));
        BigDecimal total = Amounts.ZERO;
        for (Invoice d : directs) {
            BigDecimal taken = deducted.getOrDefault(d.getId(), Amounts.ZERO);
            List<DirectInvoiceMath.RateTotal> stored = rateTotals.find(d.getId());
            BigDecimal delivered = stored.isEmpty() ? d.getGross().add(taken)
                    : stored.stream().map(DirectInvoiceMath.RateTotal::gross).reduce(Amounts.ZERO, BigDecimal::add);
            total = total.add(delivered).add(corrected.getOrDefault(d.getId(), Amounts.ZERO)).subtract(taken);
        }
        return Amounts.scale(total);
    }

    /**
     * What an advance may still amount to: the order's gross minus what DIRECT invoices invoiced outside the advances
     * ({@link #invoicedOutsideAdvances}) minus the counting advances (the ledger). An advance above it would invoice
     * VAT twice; it is refused, never booked as an overpayment.
     *
     * @param invoiced {@link #invoicedOutsideAdvances} of the order
     */
    static BigDecimal leftForAdvances(BigDecimal orderGross, BigDecimal invoiced, AdvanceLedger ledger) {
        return Amounts.scale(orderGross.subtract(invoiced).subtract(ledger.gross()));
    }

    /** Whether the order's counting advances reach its gross; asks inventory for the total only when there are any. */
    boolean covered(UUID company, UUID salesOrderId) {
        return covered(company, salesOrderId, orderGross(inventory.fetch(company, salesOrderId)));
    }

    /** {@link #covered(UUID, UUID)} against an order gross read before (outside the transaction). */
    boolean covered(UUID company, UUID salesOrderId, BigDecimal orderGross) {
        BigDecimal gross = ledger(company, salesOrderId).gross();
        return gross.signum() > 0 && gross.compareTo(orderGross) >= 0;
    }

    /**
     * The order's gross total as inventory keeps it; the sum of its priced lines when the snapshot has none. Coverage
     * and the advance limit deliberately use this contract price (VAT per line), which may differ by grosze from the
     * invoices' totals (VAT per rate group); spec §11.1 accepts that.
     */
    static BigDecimal orderGross(InvoiceSource src) {
        if (src.totalGross() != null) {
            return Amounts.scale(src.totalGross());
        }
        return orderGrossByCode(src).values().stream().reduce(Amounts.ZERO, BigDecimal::add);
    }

    /** Gross of the priced order lines per VAT code (the line gross, or its net plus the line's VAT). */
    static Map<String, BigDecimal> orderGrossByCode(InvoiceSource src) {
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
}
