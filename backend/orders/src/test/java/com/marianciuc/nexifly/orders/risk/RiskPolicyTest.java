package com.marianciuc.nexifly.orders.risk;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.risk.RiskPolicy.BuyerRisk;
import com.marianciuc.nexifly.orders.risk.RiskPolicy.Decision;

/** T-ORD-12 / note 36 §4. */
class RiskPolicyTest {

    static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    @Test
    void pomorzeBudExampleIsAllowedWith48hWindow() {
        // tier B, 40 days old, 2 unpaid, 3 990,45 gross → ALLOW (note 36 §4 example)
        var r = RiskPolicy.evaluate(new BuyerRisk("B", 60, 40, NOW.minus(Duration.ofHours(2))), 2,
                new BigDecimal("3990.45"), 80, NOW);
        assertThat(r.decision()).isEqualTo(Decision.ALLOW);
        assertThat(r.paymentWindowHours()).isEqualTo(48);
        assertThat(r.rules()).isEmpty();
    }

    @Test
    void tierDGoesToManualReview() {
        var r = RiskPolicy.evaluate(new BuyerRisk("D", 10, 400, NOW), 0, new BigDecimal("100"), null, NOW);
        assertThat(r.decision()).isEqualTo(Decision.MANUAL_REVIEW);
        assertThat(r.rules()).contains("R1");
        assertThat(r.paymentWindowHours()).isEqualTo(24);
    }

    @Test
    void ceilingAndNewCompanyRules() {
        var r = RiskPolicy.evaluate(new BuyerRisk("B", 60, 10, NOW), 0, new BigDecimal("45000"), null, NOW);
        assertThat(r.decision()).isEqualTo(Decision.MANUAL_REVIEW);
        assertThat(r.rules()).contains("R2", "R3");
    }

    @Test
    void tooManyUnpaidIsRejected() {
        var r = RiskPolicy.evaluate(new BuyerRisk("B", 60, 400, NOW), 5, new BigDecimal("100"), null, NOW);
        assertThat(r.decision()).isEqualTo(Decision.REJECT);
        assertThat(r.rules()).containsExactly("R4");
    }

    @Test
    void staleOrMissingProjectionCountsAsTierC() {
        var stale = RiskPolicy.evaluate(new BuyerRisk("A", 90, 400, NOW.minus(Duration.ofHours(49))), 0,
                new BigDecimal("16000"), null, NOW);
        assertThat(stale.effectiveTier()).isEqualTo("C");
        assertThat(stale.rules()).contains("R8", "R2");
        var missing = RiskPolicy.evaluate(null, 0, new BigDecimal("100"), null, NOW);
        assertThat(missing.decision()).isEqualTo(Decision.ALLOW);
        assertThat(missing.paymentWindowHours()).isEqualTo(24);
    }

    @Test
    void lowSellerReliabilityOnlyWarns() {
        var r = RiskPolicy.evaluate(new BuyerRisk("A", 90, 400, NOW), 0, new BigDecimal("100"), 30, NOW);
        assertThat(r.decision()).isEqualTo(Decision.ALLOW);
        assertThat(r.warnings()).containsExactly("SELLER_LOW_RELIABILITY");
    }
}
