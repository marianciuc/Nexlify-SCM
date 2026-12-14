package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure allocation rules (spec §5.2, §5.7.1): the effect table of a payment on an invoice and the FIFO plan of an
 * automatic allocation. No division, no rounding: every planned amount is an open amount or the rest of the payment.
 */
public final class AllocationRules {

    /** An item that may receive money: {@code open} is what it still accepts in the payment's direction. */
    public record OpenTarget(UUID id, String number, LocalDate dueDate, LocalDate issueDate, BigDecimal open) {
    }

    /** One row of a plan. */
    public record Planned(UUID targetId, String number, BigDecimal amount) {
    }

    /** Ascending due date (none last), then issue date, then number. */
    static final Comparator<OpenTarget> FIFO = Comparator
            .comparing(OpenTarget::dueDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(OpenTarget::issueDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(OpenTarget::number, Comparator.nullsLast(Comparator.naturalOrder()));

    private AllocationRules() {
    }

    /**
     * The most a payment of direction {@code dir} may put on an invoice with {@code payable} and {@code settled}
     * (open = payable − settled): sales IN {@code open > 0} → open; sales OUT {@code open < 0} → −open; purchase OUT
     * {@code open > 0} → open; purchase IN {@code open < 0} → −open. Empty when the target does not take money in this
     * direction (a payment target is not an invoice: always empty here).
     */
    public static Optional<BigDecimal> room(AllocationTargetType type, PaymentDirection dir, BigDecimal payable,
                                            BigDecimal settled) {
        if (type == AllocationTargetType.PAYMENT) {
            return Optional.empty();
        }
        BigDecimal open = payable.subtract(settled);
        boolean paysDebt = type == AllocationTargetType.SALES_INVOICE ? dir == PaymentDirection.IN
                : dir == PaymentDirection.OUT;
        if (paysDebt) {
            return open.signum() > 0 ? Optional.of(open) : Optional.empty();
        }
        return open.signum() < 0 ? Optional.of(open.negate()) : Optional.empty();
    }

    /** Whether {@code amount} is more than {@code limit} (a row may use the limit exactly, never a grosz more). */
    public static boolean exceeds(BigDecimal amount, BigDecimal limit) {
        return amount.compareTo(limit) > 0;
    }

    /** The change of the target's {@code settled} for {@code amount}: sales IN +, sales OUT −, purchase OUT +, purchase IN −. */
    public static BigDecimal settledDelta(AllocationTargetType type, PaymentDirection dir, BigDecimal amount) {
        return switch (type) {
            case SALES_INVOICE -> dir == PaymentDirection.IN ? amount : amount.negate();
            case PURCHASE_INVOICE -> dir == PaymentDirection.OUT ? amount : amount.negate();
            case PAYMENT -> throw new IllegalArgumentException("A payment target has no settled amount");
        };
    }

    /**
     * Spreads {@code amount} over the items with {@code open > 0} in {@link #FIFO} order, each up to its open amount,
     * and stops when the amount is used up; what is left stays unallocated. Iterates over items, never over money.
     */
    public static List<Planned> fifo(List<OpenTarget> targets, BigDecimal amount) {
        List<OpenTarget> sorted = targets.stream().filter(t -> t.open().signum() > 0).sorted(FIFO).toList();
        List<Planned> out = new ArrayList<>();
        BigDecimal rest = amount;
        for (OpenTarget t : sorted) {
            if (rest.signum() <= 0) {
                break;
            }
            BigDecimal part = t.open().min(rest);
            out.add(new Planned(t.id(), t.number(), part));
            rest = rest.subtract(part);
        }
        return out;
    }
}
