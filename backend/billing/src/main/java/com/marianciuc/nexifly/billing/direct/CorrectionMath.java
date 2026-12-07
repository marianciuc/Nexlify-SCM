package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;

/**
 * Money rules of a line-level correction (plan decision 5). Pure and static.
 *
 * <p>After-net of a corrected line: unchanged unit price → {@code round2HE(before_net × qty_after / qty_before)}
 * (0 when {@code qty_after = 0}), so a line that carries an odd grosz of a cumulative share keeps it; a changed price
 * → {@code round2HE(qty_after × price_after)}. A change of the VAT code alone keeps the net (decision 5 also lists the
 * code as a trigger for {@code qty × price}; the net does not depend on the rate, so a pure re-coding must not move a
 * grosz). VAT delta per code: see {@link #deltas(List, List)} — over all lines of the original, not only the
 * corrected rows (amends decision 5).
 */
public final class CorrectionMath {

    private CorrectionMath() {
    }

    /** One line's state; {@code net} is null on an "after" passed to {@link #correct} (it is computed). */
    public record LineState(BigDecimal quantity, BigDecimal unitPriceNet, String vatCode, BigDecimal net) {
    }

    public record CorrectedLine(LineState before, LineState after) {
    }

    public static CorrectedLine correct(LineState before, LineState after) {
        BigDecimal net;
        if (after.quantity().signum() == 0) {
            net = Amounts.ZERO;
        } else if (samePrice(before.unitPriceNet(), after.unitPriceNet())) {
            net = before.quantity().signum() == 0 ? Amounts.ZERO
                    : before.net().multiply(after.quantity()).divide(before.quantity(), 2, RoundingMode.HALF_EVEN);
        } else {
            net = after.quantity().multiply(after.unitPriceNet()).setScale(2, RoundingMode.HALF_EVEN);
        }
        return new CorrectedLine(before, new LineState(after.quantity(), after.unitPriceNet(), after.vatCode(), net));
    }

    /**
     * Whether the correction changes anything of the line (quantity, price, code or net). A line whose quantity is 0
     * before and after with equal nets is unchanged whatever happens to its price or code.
     */
    public static boolean changed(CorrectedLine c) {
        if (c.before().quantity().signum() == 0 && c.after().quantity().signum() == 0
                && c.before().net().compareTo(c.after().net()) == 0) {
            return false; // a zeroed line has no value to correct; a new price or code on it moves nothing
        }
        return c.before().quantity().compareTo(c.after().quantity()) != 0
                || !samePrice(c.before().unitPriceNet(), c.after().unitPriceNet())
                || !Objects.equals(c.before().vatCode(), c.after().vatCode())
                || c.before().net().compareTo(c.after().net()) != 0;
    }

    /** Signed totals of corrected lines alone (no other lines on the invoice). */
    public static List<RateTotal> deltas(List<CorrectedLine> lines) {
        return deltas(lines, List.of());
    }

    /**
     * Signed totals per VAT code (display order 23, 8, 5, 0, ZW, NP) for the codes the corrected rows touch, even at
     * zero. {@code others}: the states of the original's lines this correction leaves unchanged. Δ net = Σ of the
     * rows' net deltas; Δ VAT = {@code percentOf(Σ nets of ALL lines at the code after) − percentOf(Σ before)}, so the
     * VAT of a series of corrections telescopes to the original's VAT per rate group to the grosz (this amends
     * decision 5, which took the VAT over the corrected rows only and left a grosz behind after partial corrections).
     */
    public static List<RateTotal> deltas(List<CorrectedLine> lines, List<LineState> others) {
        Map<String, BigDecimal> before = new LinkedHashMap<>();
        Map<String, BigDecimal> after = new LinkedHashMap<>();
        for (CorrectedLine l : lines) {
            before.merge(l.before().vatCode(), l.before().net(), BigDecimal::add);
            after.merge(l.after().vatCode(), l.after().net(), BigDecimal::add);
            before.putIfAbsent(l.after().vatCode(), Amounts.ZERO);
            after.putIfAbsent(l.before().vatCode(), Amounts.ZERO);
        }
        Map<String, BigDecimal> unchanged = new LinkedHashMap<>();
        for (LineState o : others) {
            unchanged.merge(o.vatCode(), o.net(), BigDecimal::add);
        }
        Map<String, BigDecimal> order = new LinkedHashMap<>();
        before.keySet().forEach(c -> order.put(c, Amounts.ZERO));
        return DirectInvoiceMath.totalsByCode(order).stream().map(t -> {
            String code = t.vatCode();
            BigDecimal rest = unchanged.getOrDefault(code, BigDecimal.ZERO);
            BigDecimal b = Amounts.scale(before.get(code));
            BigDecimal a = Amounts.scale(after.get(code));
            BigDecimal net = a.subtract(b);
            BigDecimal vat = DirectInvoiceMath.vatOf(a.add(rest), code).subtract(DirectInvoiceMath.vatOf(b.add(rest), code));
            return new RateTotal(code, net, vat, net.add(vat));
        }).toList();
    }

    /**
     * Delta of one VAT part of an advance: its VAT was taken out of the gross, so the "before" VAT is the stored one,
     * not {@code percentOf(net)}; the after VAT is {@code percentOf(afterNet)}. Zeroing an advance part therefore takes
     * back exactly its gross.
     */
    public static RateTotal advanceDelta(String vatCode, BigDecimal beforeNet, BigDecimal beforeVat, BigDecimal afterNet) {
        if (afterNet.compareTo(beforeNet) == 0) {
            return new RateTotal(vatCode, Amounts.ZERO, Amounts.ZERO, Amounts.ZERO);
        }
        BigDecimal net = Amounts.scale(afterNet.subtract(beforeNet));
        BigDecimal vat = DirectInvoiceMath.vatOf(afterNet, vatCode).subtract(Amounts.scale(beforeVat));
        return new RateTotal(vatCode, net, vat, net.add(vat));
    }

    private static boolean samePrice(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }
}
