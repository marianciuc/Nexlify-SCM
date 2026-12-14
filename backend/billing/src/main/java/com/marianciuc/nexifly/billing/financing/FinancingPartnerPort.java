package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The deferred-payment partner ("kup teraz, zapłać później"): decides whether a buyer may defer a payment, pays the seller
 * at once and collects from the buyer later. <b>No real partner exists</b>; {@link SimulatedFinancingPartner} is a
 * deterministic stand-in (credit limit by credit tier, no network). A real adapter would replace it behind this port.
 */
public interface FinancingPartnerPort {

    /** Short partner name stored on the agreement. */
    String name();

    /**
     * @param creditTier buyer credit tier A–D (vault 36)
     * @param exposure   buyer's financed amount that is not repaid yet
     * @param overdue    the buyer has an overdue agreement
     */
    Decision assess(UUID buyerCompanyId, String creditTier, BigDecimal amount, BigDecimal exposure, boolean overdue);

    /** The partner pays the seller {@code amount} now; returns the partner's reference. */
    String disburse(UUID agreementId, UUID sellerCompanyId, BigDecimal amount);

    /** The buyer repaid the partner; returns the partner's receipt reference. */
    String collect(UUID agreementId, BigDecimal amount);

    /**
     * @param limit     the buyer's credit limit (PLN); {@code available} = limit - exposure (never negative)
     * @param reason    when declined: OVERDUE_AGREEMENT | LIMIT_EXCEEDED | NOT_ELIGIBLE
     */
    record Decision(boolean approved, BigDecimal limit, BigDecimal available, String reason) {
    }
}
