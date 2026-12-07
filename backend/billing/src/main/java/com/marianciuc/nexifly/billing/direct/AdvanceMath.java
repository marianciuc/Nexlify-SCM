package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;

/**
 * Money rules of advance (ZAL) and settlement (ROZ) invoices (spec §4.5, plan decision 4). Pure and static.
 *
 * <p>An advance is split over the VAT codes of its order in proportion to the order's gross per code; each part's
 * VAT is taken out of its gross. A settlement invoice deducts the unconsumed advance FIFO per VAT code, never more
 * than its own gross at that code. Deduction is gross-first: only gross is exact over an advance's life; the net and
 * VAT of a settlement's deductions are driven by the invoice so that nothing it leaves due is negative (this relaxes
 * decision 4's "the last consumption takes its exact remaining net and VAT"). What is left of an advance is tracked in
 * gross only; its net/VAT, where shown, is {@code part(code, remainingGross)}.
 */
public final class AdvanceMath {

    /** Display and tie-break order: higher rates first. */
    private static final List<String> CODES = List.of("23", "8", "5", "0", "ZW", "NP");

    private AdvanceMath() {
    }

    /** One VAT code's share of an advance. */
    public record RatePart(String vatCode, BigDecimal gross, BigDecimal net, BigDecimal vat) {
    }

    /**
     * What is left of one advance at one VAT code (its part's gross minus the deducted gross of non-cancelled ROZ).
     * Only {@code gross} is used; {@code net}/{@code vat} are informational ({@code part(code, gross)}).
     */
    public record AdvanceRemainder(UUID advanceInvoiceId, Instant issuedAt, String vatCode, BigDecimal gross,
                                   BigDecimal net, BigDecimal vat) {
    }

    /** What a settlement invoice takes from one advance at one VAT code. */
    public record Deduction(UUID advanceInvoiceId, String vatCode, BigDecimal gross, BigDecimal net, BigDecimal vat) {
    }

    /**
     * Parts of {@code amountGross} per VAT code: {@code round2HE(amount × orderGross(code) / Σ orderGross)}; the
     * rounding remainder goes to the code with the largest order gross (tie → higher rate), so the parts add up to
     * the amount. Codes without order gross and parts that round to zero are left out.
     */
    public static List<RatePart> split(BigDecimal amountGross, Map<String, BigDecimal> orderGrossByVat) {
        List<String> codes = orderGrossByVat.entrySet().stream()
                .filter(e -> e.getValue() != null && e.getValue().signum() > 0)
                .map(Map.Entry::getKey)
                .sorted(Comparator.comparingInt(AdvanceMath::rank))
                .toList();
        if (codes.isEmpty()) {
            return List.of();
        }
        BigDecimal total = codes.stream().map(orderGrossByVat::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<BigDecimal> grosses = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        String largest = codes.getFirst();
        for (String code : codes) {
            BigDecimal g = amountGross.multiply(orderGrossByVat.get(code)).divide(total, 2, RoundingMode.HALF_EVEN);
            grosses.add(g);
            sum = sum.add(g);
            // codes are in rate order, so a strict comparison keeps the higher rate on a tie
            if (orderGrossByVat.get(code).compareTo(orderGrossByVat.get(largest)) > 0) {
                largest = code;
            }
        }
        int at = codes.indexOf(largest);
        grosses.set(at, grosses.get(at).add(amountGross.subtract(sum)));
        List<RatePart> out = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            if (grosses.get(i).signum() > 0) {
                out.add(part(codes.get(i), grosses.get(i)));
            }
        }
        return out;
    }

    /** Net {@code round2HE(gross × 100 / (100 + rate))} and VAT = gross − net; 0, ZW and NP are all net. */
    public static RatePart part(String vatCode, BigDecimal gross) {
        BigDecimal g = Amounts.scale(gross);
        BigDecimal net = netOf(g, vatCode);
        return new RatePart(vatCode, g, net, g.subtract(net));
    }

    /**
     * Deductions per VAT code in gross: the remainders FIFO by {@code issuedAt} (then advance id), each taking
     * {@code min(remaining gross, what is left of the invoice gross at that code)}; each row's net/VAT is
     * {@code part(code, rowGross)}. {@link #settle} replaces the net/VAT by the invoice-driven split.
     */
    public static List<Deduction> deduct(List<AdvanceRemainder> fifo, Map<String, BigDecimal> invoiceGrossByVat) {
        List<AdvanceRemainder> ordered = fifo.stream()
                .sorted(Comparator.comparing(AdvanceRemainder::issuedAt)
                        .thenComparing(AdvanceRemainder::advanceInvoiceId))
                .toList();
        List<String> codes = invoiceGrossByVat.keySet().stream().sorted(Comparator.comparingInt(AdvanceMath::rank))
                .toList();
        List<Deduction> out = new ArrayList<>();
        for (String code : codes) {
            BigDecimal budget = invoiceGrossByVat.get(code) == null ? BigDecimal.ZERO : invoiceGrossByVat.get(code);
            for (AdvanceRemainder r : ordered) {
                if (budget.signum() <= 0) {
                    break;
                }
                if (!r.vatCode().equals(code) || r.gross().signum() <= 0) {
                    continue;
                }
                RatePart p = part(code, r.gross().min(budget));
                out.add(new Deduction(r.advanceInvoiceId(), code, p.gross(), p.net(), p.vat()));
                budget = budget.subtract(p.gross());
            }
        }
        return out;
    }

    /** Deductions of a settlement invoice and what it leaves due per VAT code. */
    public record Settlement(List<Deduction> deductions, List<RateTotal> due) {

        public BigDecimal dueNet() {
            return due.stream().map(RateTotal::net).reduce(Amounts.ZERO, BigDecimal::add);
        }

        public BigDecimal dueVat() {
            return due.stream().map(RateTotal::vat).reduce(Amounts.ZERO, BigDecimal::add);
        }
    }

    /**
     * A settlement invoice with invoice totals {@code (N, V, G)} per code and open remainder gross {@code R}:
     * deducted gross {@code D = min(G, R)}, due gross {@code G − D}; due net/VAT {@code (N, V)} when nothing is
     * deducted, {@code (0, 0)} when nothing is due, else {@code part(code, dueGross).net} clamped to
     * {@code [max(0, dueGross − V), min(N, dueGross)]}. So the due amounts are never negative, add up to the due
     * gross and never exceed the invoice's. The rows (gross FIFO, exact) share the deducted net {@code N − dueNet}:
     * {@code part(code, rowGross).net} each, the last taking the rest, then moved between rows (latest first) so
     * that {@code 0 ≤ net ≤ gross} — feasible because {@code 0 ≤ N − dueNet ≤ D}.
     */
    public static Settlement settle(List<AdvanceRemainder> fifo, List<RateTotal> invoiceTotals) {
        Map<String, BigDecimal> grossByCode = new java.util.LinkedHashMap<>();
        invoiceTotals.forEach(t -> grossByCode.merge(t.vatCode(), t.gross(), BigDecimal::add));
        List<Deduction> byGross = deduct(fifo, grossByCode);
        List<Deduction> rows = new ArrayList<>();
        List<RateTotal> due = new ArrayList<>();
        for (RateTotal t : invoiceTotals) {
            String code = t.vatCode();
            List<Deduction> atCode = byGross.stream().filter(d -> d.vatCode().equals(code)).toList();
            BigDecimal deducted = atCode.stream().map(Deduction::gross).reduce(Amounts.ZERO, BigDecimal::add);
            BigDecimal dueGross = Amounts.scale(t.gross().subtract(deducted));
            BigDecimal dueNet;
            if (deducted.signum() == 0) {
                dueNet = Amounts.scale(t.net());
            } else if (dueGross.signum() == 0) {
                dueNet = Amounts.ZERO;
            } else {
                BigDecimal lo = dueGross.subtract(t.vat()).max(BigDecimal.ZERO);
                BigDecimal hi = t.net().min(dueGross);
                dueNet = Amounts.scale(part(code, dueGross).net().max(lo).min(hi));
            }
            due.add(new RateTotal(code, dueNet, dueGross.subtract(dueNet), dueGross));
            rows.addAll(shareNet(atCode, Amounts.scale(t.net().subtract(dueNet))));
        }
        return new Settlement(rows, due);
    }

    /** The rows' nets: {@code part} each, the last the rest, then kept within {@code [0, gross]} (latest first). */
    private static List<Deduction> shareNet(List<Deduction> rows, BigDecimal deductedNet) {
        if (rows.isEmpty()) {
            return rows;
        }
        BigDecimal[] net = new BigDecimal[rows.size()];
        BigDecimal others = BigDecimal.ZERO;
        for (int i = 0; i < rows.size() - 1; i++) {
            net[i] = rows.get(i).net();
            others = others.add(net[i]);
        }
        int last = rows.size() - 1;
        net[last] = deductedNet.subtract(others);
        // clamp every row, then put the clamped difference back where there is room, latest first
        BigDecimal excess = BigDecimal.ZERO;
        for (int i = 0; i <= last; i++) {
            BigDecimal clamped = net[i].max(BigDecimal.ZERO).min(rows.get(i).gross());
            excess = excess.add(net[i].subtract(clamped));
            net[i] = clamped;
        }
        for (int i = last; i >= 0 && excess.signum() != 0; i--) {
            BigDecimal room = excess.signum() > 0 ? rows.get(i).gross().subtract(net[i]) : net[i].negate();
            BigDecimal move = excess.signum() > 0 ? excess.min(room) : excess.max(room);
            net[i] = net[i].add(move);
            excess = excess.subtract(move);
        }
        List<Deduction> out = new ArrayList<>(rows.size());
        for (int i = 0; i <= last; i++) {
            Deduction d = rows.get(i);
            out.add(new Deduction(d.advanceInvoiceId(), d.vatCode(), d.gross(), net[i], d.gross().subtract(net[i])));
        }
        return out;
    }

    private static BigDecimal netOf(BigDecimal gross, String vatCode) {
        return switch (vatCode) {
            case "23", "8", "5" -> gross.multiply(Amounts.HUNDRED)
                    .divide(Amounts.HUNDRED.add(new BigDecimal(vatCode)), 2, RoundingMode.HALF_EVEN);
            default -> gross;
        };
    }

    private static int rank(String code) {
        int i = CODES.indexOf(code);
        return i < 0 ? CODES.size() : i;
    }
}
