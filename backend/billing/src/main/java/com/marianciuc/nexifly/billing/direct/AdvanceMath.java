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
                    RatePart p = part(code, budget);
                    out.add(new Deduction(r.advanceInvoiceId(), code, p.gross(), p.net(), p.vat()));
                    budget = BigDecimal.ZERO;
                }
            }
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
