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
 * VAT is taken out of its gross. A settlement invoice deducts the unconsumed advance parts FIFO per VAT code, never
 * more than its own gross at that code.
 */
public final class AdvanceMath {

    /** Display and tie-break order: higher rates first. */
    private static final List<String> CODES = List.of("23", "8", "5", "0", "ZW", "NP");

    private AdvanceMath() {
    }

    /** One VAT code's share of an advance. */
    public record RatePart(String vatCode, BigDecimal gross, BigDecimal net, BigDecimal vat) {
    }

    /** What is left of one advance at one VAT code (its part minus the deductions of non-cancelled ROZ). */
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
     * Deductions of a settlement invoice: per VAT code, the remainders FIFO by {@code issuedAt} (then advance id),
     * each taking {@code min(remainder, what is left of the invoice gross at that code)}. Taking a whole remainder
     * takes its exact net and VAT; a partial take splits its gross like an advance part.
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
                if (r.gross().compareTo(budget) <= 0) {
                    out.add(new Deduction(r.advanceInvoiceId(), code, Amounts.scale(r.gross()), Amounts.scale(r.net()),
                            Amounts.scale(r.vat())));
                    budget = budget.subtract(r.gross());
                } else {
                    out.add(partialTake(r, budget));
                    budget = BigDecimal.ZERO;
                }
            }
        }
        return out;
    }

    /**
     * A partial take of {@code take < r.gross}: split like an advance part, but never more net or more VAT than the
     * remainder has (rounding drift of earlier takes); the gross is exact.
     */
    private static Deduction partialTake(AdvanceRemainder r, BigDecimal take) {
        RatePart p = part(r.vatCode(), take);
        BigDecimal net = p.net().min(r.net().max(BigDecimal.ZERO));
        BigDecimal vat = p.gross().subtract(net);
        BigDecimal maxVat = r.vat().max(BigDecimal.ZERO);
        if (vat.compareTo(maxVat) > 0) {
            vat = maxVat;
            net = p.gross().subtract(vat);
        }
        return new Deduction(r.advanceInvoiceId(), r.vatCode(), p.gross(), net, vat);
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
     * {@link #deduct} plus the amounts due per VAT code ({@code invoice − deductions}), kept whole: due gross, net and
     * VAT are never negative, net + VAT = gross, and a code with nothing due has 0 net and 0 VAT. The invoice's VAT is
     * HALF_UP on the sum of its nets while an advance part takes its net out of the gross, so a grosz of drift can
     * appear; it is moved between net and VAT of the deductions at that code (latest first, their gross unchanged)
     * until the due amounts equal {@code part(code, dueGross)}. A partial take keeps within its remainder's net and
     * VAT; a take of a whole remainder may absorb the drift, which leaves at most a grosz of net/VAT on a remainder
     * whose gross is 0 — never deducted again (only remainders with gross > 0 are open).
     */
    public static Settlement settle(List<AdvanceRemainder> fifo, List<RateTotal> invoiceTotals) {
        Map<String, BigDecimal> grossByCode = new java.util.LinkedHashMap<>();
        invoiceTotals.forEach(t -> grossByCode.merge(t.vatCode(), t.gross(), BigDecimal::add));
        List<Deduction> deductions = new ArrayList<>(deduct(fifo, grossByCode));
        List<RateTotal> due = new ArrayList<>();
        for (RateTotal t : invoiceTotals) {
            String code = t.vatCode();
            BigDecimal g = t.gross();
            BigDecimal n = t.net();
            BigDecimal v = t.vat();
            for (Deduction d : deductions) {
                if (d.vatCode().equals(code)) {
                    g = g.subtract(d.gross());
                    n = n.subtract(d.net());
                    v = v.subtract(d.vat());
                }
            }
            boolean broken = n.signum() < 0 || v.signum() < 0 || (g.signum() == 0 && (n.signum() != 0 || v.signum() != 0));
            if (broken) {
                RatePart target = part(code, g);
                // moving s from a deduction's VAT to its net lowers the due net by s and raises the due VAT by s
                BigDecimal need = n.subtract(target.net());
                for (int i = deductions.size() - 1; i >= 0 && need.signum() != 0; i--) {
                    Deduction d = deductions.get(i);
                    if (!d.vatCode().equals(code)) {
                        continue;
                    }
                    BigDecimal lo = d.net().negate();
                    BigDecimal hi = d.vat();
                    AdvanceRemainder r = remainderOf(fifo, d);
                    if (r != null && d.gross().compareTo(r.gross()) < 0) {
                        lo = lo.max(d.vat().subtract(r.vat()));
                        hi = hi.min(r.net().subtract(d.net()));
                    }
                    BigDecimal s = need.max(lo).min(hi);
                    if (s.signum() != 0) {
                        deductions.set(i, new Deduction(d.advanceInvoiceId(), code, d.gross(), d.net().add(s),
                                d.vat().subtract(s)));
                        n = n.subtract(s);
                        v = v.add(s);
                        need = need.subtract(s);
                    }
                }
            }
            due.add(new RateTotal(code, Amounts.scale(n), Amounts.scale(v), Amounts.scale(g)));
        }
        return new Settlement(deductions, due);
    }

    private static AdvanceRemainder remainderOf(List<AdvanceRemainder> fifo, Deduction d) {
        for (AdvanceRemainder r : fifo) {
            if (r.advanceInvoiceId().equals(d.advanceInvoiceId()) && r.vatCode().equals(d.vatCode())) {
                return r;
            }
        }
        return null;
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
