package com.marianciuc.nexifly.billing.direct;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.CorrectionMath.CorrectedLine;
import com.marianciuc.nexifly.billing.direct.CorrectionMath.LineState;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.billing.invoice.InvoiceStatus;

/**
 * The state of an original invoice's lines through its corrections. A correction row holds the line's state AFTER
 * it ({@code quantity}, {@code unit_price_net}, {@code vat_code}, {@code net/vat/gross_amount}, {@code base_quantity})
 * and the state before it in {@code before_*}. The current state of an original line is the row of its latest
 * non-cancelled correction (by issue time, then number), else the original line. Only the latest non-cancelled
 * correction may be cancelled, so the chain never has holes. Pure and static.
 */
final class CorrectionStates {

    /**
     * Issue order of corrections: by number (gap-free and monotonic per issuer and series under the order lock;
     * {@code FK/yyyy/MM/nnnnn} sorts as text across months and years), then issue time. A clock step back cannot
     * make an earlier correction look latest.
     */
    static final Comparator<Invoice> ISSUE_ORDER = Comparator.comparing(Invoice::getNumber)
            .thenComparing(Invoice::getIssuedAt);

    private CorrectionStates() {
    }

    static boolean live(Invoice inv) {
        return inv.getStatus() != InvoiceStatus.CANCELLED;
    }

    /**
     * Original line id → the line holding its state just before {@code upTo} (the non-cancelled corrections issued
     * before it), or the current state when {@code upTo} is null.
     */
    static Map<UUID, InvoiceLine> before(Invoice original, List<Invoice> corrections, Invoice upTo) {
        Map<UUID, InvoiceLine> out = new HashMap<>();
        original.getLines().forEach(l -> out.put(l.getId(), l));
        corrections.stream()
                .filter(c -> original.getId().equals(c.getCorrectsInvoiceId()) && live(c))
                .filter(c -> upTo == null || (!c.getId().equals(upTo.getId()) && ISSUE_ORDER.compare(c, upTo) < 0))
                .sorted(ISSUE_ORDER)
                .forEach(c -> c.getLines().forEach(r -> {
                    if (r.getCorrectsLineId() != null && out.containsKey(r.getCorrectsLineId())) {
                        out.put(r.getCorrectsLineId(), r);
                    }
                }));
        return out;
    }

    /** Whether {@code c} is the latest non-cancelled correction of its original ({@code siblings}: all of them). */
    static boolean latestLive(Invoice c, List<Invoice> siblings) {
        return siblings.stream().filter(CorrectionStates::live).max(ISSUE_ORDER)
                .map(last -> last.getId().equals(c.getId())).orElse(false);
    }

    static LineState state(InvoiceLine l) {
        return new LineState(l.getQuantity(), l.getUnitPriceNet(), l.getVatCode(), l.getNet());
    }

    /**
     * Signed totals per VAT code of a correction whose rows are {@code rows} and whose lines' states before it are
     * {@code before}: VAT per rate group over all the original's lines (before and after this correction) for a VAT or settlement original; for an advance each row is
     * its own part ({@link CorrectionMath#advanceDelta}).
     */
    static List<RateTotal> totals(Invoice original, Map<UUID, InvoiceLine> before, List<InvoiceLine> rows) {
        if (original.getKind() == InvoiceKind.ADVANCE) {
            List<RateTotal> out = new ArrayList<>();
            for (InvoiceLine r : rows) {
                InvoiceLine b = before.get(r.getCorrectsLineId());
                out.add(CorrectionMath.advanceDelta(r.getVatCode(), b.getNet(), b.getVat(), r.getNet()));
            }
            return out;
        }
        List<CorrectedLine> lines = rows.stream()
                .map(r -> new CorrectedLine(state(before.get(r.getCorrectsLineId())), state(r)))
                .toList();
        java.util.Set<UUID> corrected = new java.util.HashSet<>();
        rows.forEach(r -> corrected.add(r.getCorrectsLineId()));
        List<LineState> others = original.getLines().stream()
                .filter(l -> !corrected.contains(l.getId()))
                .map(l -> state(before.get(l.getId())))
                .toList();
        return CorrectionMath.deltas(lines, others);
    }
}
