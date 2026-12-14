package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * SIMULATED partner. Rule: limit by credit tier (A/B/C/D from {@link FinancingProperties}); an overdue agreement blocks
 * new ones; an amount above what is left of the limit is declined. Disbursement and collection only return references.
 */
@Slf4j
@Component
public class SimulatedFinancingPartner implements FinancingPartnerPort {

    private final FinancingProperties props;

    public SimulatedFinancingPartner(FinancingProperties props) {
        this.props = props;
        log.warn("FINANCING PARTNER = SIMULATED (no real partner exists). Agreements are bookkeeping only.");
    }

    @Override
    public String name() {
        return "SIMULATED";
    }

    @Override
    public Decision assess(UUID buyerCompanyId, String creditTier, BigDecimal amount, BigDecimal exposure, boolean overdue) {
        BigDecimal limit = Amounts.scale(props.limit(creditTier));
        BigDecimal available = Amounts.max0(limit.subtract(exposure));
        if (limit.signum() == 0) {
            return new Decision(false, limit, available, "NOT_ELIGIBLE");
        }
        if (overdue) {
            return new Decision(false, limit, available, "OVERDUE_AGREEMENT");
        }
        if (amount.compareTo(available) > 0) {
            return new Decision(false, limit, available, "LIMIT_EXCEEDED");
        }
        return new Decision(true, limit, available, null);
    }

    @Override
    public String disburse(UUID agreementId, UUID sellerCompanyId, BigDecimal amount) {
        return "sim-pay-" + agreementId.toString().replace("-", "").substring(0, 16);
    }

    @Override
    public String collect(UUID agreementId, BigDecimal amount) {
        return "sim-rcpt-" + agreementId.toString().replace("-", "").substring(0, 16);
    }
}
