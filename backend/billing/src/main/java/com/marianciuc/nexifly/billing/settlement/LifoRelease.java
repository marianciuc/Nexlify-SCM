package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;

/**
 * Which allocations to give back when an invoice's {@code settled} exceeds what is now payable (spec §5.8.2, example
 * §14.2): newest first, each released in full while the excess is not smaller than it; the last one touched is
 * released and re-created on its remainder. Pure; amounts are compared with {@code compareTo}/{@code signum} only.
 */
public final class LifoRelease {

    private LifoRelease() {
    }

    /** A live allocation on the invoice. */
    public record LiveAllocation(UUID id, BigDecimal amount) {
    }

    /** Release {@code allocationId}; {@code remainder} 0 = in full, {@code > 0} = re-create it on that amount. */
    public record Step(UUID allocationId, BigDecimal remainder) {
    }

    /**
     * The steps for {@code excess} over {@code newestFirst}; nothing for an excess ≤ 0. An excess above the sum of the
     * allocations releases them all (the caller's invariant M3 rules that out).
     */
    public static List<Step> plan(List<LiveAllocation> newestFirst, BigDecimal excess) {
        List<Step> out = new ArrayList<>();
        BigDecimal left = excess == null ? Amounts.ZERO : excess;
        for (LiveAllocation a : newestFirst) {
            if (left.signum() <= 0) {
                break;
            }
            if (left.compareTo(a.amount()) >= 0) {
                out.add(new Step(a.id(), Amounts.ZERO));
                left = left.subtract(a.amount());
            } else {
                out.add(new Step(a.id(), Amounts.scale(a.amount().subtract(left))));
                left = Amounts.ZERO;
            }
        }
        return out;
    }
}
