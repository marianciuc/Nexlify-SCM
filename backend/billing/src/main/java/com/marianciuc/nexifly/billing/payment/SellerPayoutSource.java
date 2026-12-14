package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Real money flows to a seller (provider transfers, financing payouts, bank payouts), read by the seller finance screen.
 * Implemented by {@code connect} and {@code financing}; {@code finance} sees only this port.
 */
public interface SellerPayoutSource {

    /** {@code status}: PAID | PLANNED | FAILED; {@code source}: STRIPE_TRANSFER | FINANCING | STRIPE_PAYOUT. */
    record PayoutRow(String id, Instant date, BigDecimal amount, String status, String source, String orderNumber,
                     String reference) {
    }

    List<PayoutRow> payoutsOf(UUID sellerCompanyId);

    /** Payments of the seller that already have a real transfer row (the forecast skips them). */
    Set<UUID> coveredPayments(UUID sellerCompanyId);
}
