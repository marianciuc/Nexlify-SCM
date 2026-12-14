package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;

/**
 * Money rules of invoices issued from a sales order (spec §4.3, §11.1; plan decision 3). Pure and static.
 *
 * <p>The net of an invoice line is a cumulative share of the order line's net, never quantity × price:
 * {@code round2HE(lineNet × to / base) − round2HE(lineNet × from / base)} over the base-unit range
 * {@code (from, to]} the invoice covers. All invoices of a line therefore add up to its {@code lineNet} to the grosz.
 * The unit price on the invoice is informational: the order's price per ORDER unit, or — when the quantity is not a
 * whole number of order units — converted to the base unit. Base quantities (WZ, issued, invoiced) are never
 * multiplied by the order-unit price.
 */
public final class DirectInvoiceMath {

    /** Display order of the rate groups. */
    private static final List<String> CODES = List.of("23", "8", "5", "0", "ZW", "NP");

    private DirectInvoiceMath() {
    }

    /** Quantity, unit label and unit net price (scale 4) printed on an invoice line. */
    public record UnitChoice(BigDecimal quantity, String unit, BigDecimal unitPriceNet) {
    }

    /** Totals of one VAT code; VAT on the sum of the nets of that code. */
    public record RateTotal(String vatCode, BigDecimal net, BigDecimal vat, BigDecimal gross) {
    }

    /**
     * @param from null when all covered WZ were posted on one day ({@code to} is then the sale date)
     */
    public record SaleDates(LocalDate from, LocalDate to) {
    }

    /** One invoice line to be issued; {@code (fromBase, toBase]} is the base-unit range of the order line it covers. */
    public record PlannedLine(UUID orderLineId, UUID productId, String sku, String name, int fromBase, int toBase,
                              BigDecimal quantity, String unit, BigDecimal unitPriceNet, BigDecimal net, String vatCode) {

        public int baseDelta() {
            return toBase - fromBase;
        }
    }

    /** {@code round2HE(lineNet × to / base) − round2HE(lineNet × from / base)}; 0 for an empty range or base. */
    public static BigDecimal cumulativeNet(BigDecimal lineNet, int baseQuantity, int fromBase, int toBase) {
        if (baseQuantity <= 0 || toBase == fromBase) {
            return Amounts.ZERO;
        }
        return share(lineNet, baseQuantity, toBase).subtract(share(lineNet, baseQuantity, fromBase));
    }

    private static BigDecimal share(BigDecimal lineNet, int baseQuantity, int upTo) {
        return lineNet.multiply(BigDecimal.valueOf(upTo))
                .divide(BigDecimal.valueOf(baseQuantity), 2, RoundingMode.HALF_EVEN);
    }

    /**
     * Order unit when {@code deltaBase} is a whole number of order units, else the base unit with the price per base
     * unit {@code round4HE(unitNetPrice × quantity / baseQuantity)}.
     */
    public static UnitChoice unit(int deltaBase, int quantity, int baseQuantity, String unit, String baseUnit,
                                  BigDecimal unitNetPrice) {
        long scaled = (long) deltaBase * quantity;
        if (quantity > 0 && baseQuantity > 0 && scaled % baseQuantity == 0) {
            return new UnitChoice(BigDecimal.valueOf(scaled / baseQuantity), unit, unitNetPrice.setScale(4, RoundingMode.HALF_EVEN));
        }
        BigDecimal perBase = unitNetPrice.multiply(BigDecimal.valueOf(quantity))
                .divide(BigDecimal.valueOf(baseQuantity), 4, RoundingMode.HALF_EVEN);
        return new UnitChoice(BigDecimal.valueOf(deltaBase), baseUnit == null ? unit : baseUnit, perBase);
    }

    /** VAT of a net at a code: {@code Amounts.percentOf} for 23/8/5, zero for 0, ZW and NP. */
    public static BigDecimal vatOf(BigDecimal net, String vatCode) {
        return switch (vatCode) {
            case "23", "8", "5" -> Amounts.percentOf(net, new BigDecimal(vatCode));
            default -> Amounts.ZERO;
        };
    }

    /** Numeric rate for the legacy {@code vat_rate} column; null for ZW and NP. */
    public static BigDecimal rateOf(String vatCode) {
        return switch (vatCode) {
            case "23", "8", "5", "0" -> new BigDecimal(vatCode);
            default -> null;
        };
    }

    /** Position of a VAT code in the display order 23, 8, 5, 0, ZW, NP (unknown codes last). */
    static int displayOrder(String vatCode) {
        return CODES.contains(vatCode) ? CODES.indexOf(vatCode) : CODES.size();
    }

    public static List<RateTotal> totals(List<PlannedLine> lines) {
        Map<String, BigDecimal> netByCode = new HashMap<>();
        for (PlannedLine l : lines) {
            netByCode.merge(l.vatCode(), l.net(), BigDecimal::add);
        }
        return totalsByCode(netByCode);
    }

    /** Rate groups from the nets per code, in the order 23, 8, 5, 0, ZW, NP (unknown codes last). */
    public static List<RateTotal> totalsByCode(Map<String, BigDecimal> netByCode) {
        List<String> codes = new ArrayList<>(netByCode.keySet());
        codes.sort(java.util.Comparator.comparingInt(c -> CODES.contains(c) ? CODES.indexOf(c) : CODES.size()));
        List<RateTotal> out = new ArrayList<>();
        for (String code : codes) {
            BigDecimal net = Amounts.scale(netByCode.get(code));
            BigDecimal vat = vatOf(net, code);
            out.add(new RateTotal(code, net, vat, net.add(vat)));
        }
        return out;
    }

    /**
     * Sale date(s) of an invoice: the posting dates of the WZ documents it covers. A WZ covers a line when the
     * cumulative base range it issued of that line ({@code (before, before + qty]}, WZ in posting order) intersects
     * the invoiced range {@code (fromBase, toBase]}. One day → {@code from = null}; no WZ → both null.
     */
    public static SaleDates saleDates(List<InvoiceSource.Issue> issues, Map<UUID, int[]> coveredRangeByLine) {
        Map<UUID, Integer> cumulative = new HashMap<>();
        LocalDate min = null;
        LocalDate max = null;
        for (InvoiceSource.Issue issue : issues) {
            boolean covered = false;
            for (InvoiceSource.IssueLine l : issue.lines()) {
                int before = cumulative.getOrDefault(l.orderLineId(), 0);
                int after = before + l.baseQuantity();
                cumulative.put(l.orderLineId(), after);
                int[] range = coveredRangeByLine.get(l.orderLineId());
                if (range != null && before < range[1] && after > range[0]) {
                    covered = true;
                }
            }
            if (covered) {
                LocalDate d = issue.postedDate();
                min = min == null || d.isBefore(min) ? d : min;
                max = max == null || d.isAfter(max) ? d : max;
            }
        }
        return new SaleDates(min != null && min.equals(max) ? null : min, max);
    }

    /**
     * Lines of a VAT invoice: per order line, the issued and not yet invoiced base range
     * {@code (invoiced, issued]}. A line whose issued quantity dropped below the invoiced one (WZ storno) is skipped —
     * never a negative line; that is a correction's job.
     */
    public static List<PlannedLine> planDirect(InvoiceSource src, Map<UUID, Integer> invoicedBase) {
        List<PlannedLine> out = new ArrayList<>();
        for (InvoiceSource.Line l : src.lines()) {
            int from = invoicedBase.getOrDefault(l.orderLineId(), 0);
            int to = l.issuedBase();
            if (to <= from) {
                continue;
            }
            out.add(plan(l, from, to));
        }
        return out;
    }

    /** Lines of a pro forma: every order line in full, in its order unit. */
    public static List<PlannedLine> planProforma(InvoiceSource src) {
        List<PlannedLine> out = new ArrayList<>();
        for (InvoiceSource.Line l : src.lines()) {
            if (l.baseQuantity() > 0) {
                out.add(plan(l, 0, l.baseQuantity()));
            }
        }
        return out;
    }

    private static PlannedLine plan(InvoiceSource.Line l, int from, int to) {
        if (l.unitNetPrice() == null || l.lineNet() == null) {
            throw DirectInvoiceErrors.priceMissing(l.lineNo());
        }
        UnitChoice u = unit(to - from, l.quantity(), l.baseQuantity(), l.unit(), l.baseUnit(), l.unitNetPrice());
        return new PlannedLine(l.orderLineId(), l.productId(), l.sku(), l.name(), from, to, u.quantity(), u.unit(),
                u.unitPriceNet(), cumulativeNet(l.lineNet(), l.baseQuantity(), from, to), l.vatRate());
    }

    /** {@code orderLineId → {fromBase, toBase}} of planned lines, for {@link #saleDates}. */
    public static Map<UUID, int[]> ranges(List<PlannedLine> lines) {
        Map<UUID, int[]> out = new LinkedHashMap<>();
        lines.forEach(l -> out.put(l.orderLineId(), new int[] {l.fromBase(), l.toBase()}));
        return out;
    }
}
