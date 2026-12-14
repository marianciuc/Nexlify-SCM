package com.marianciuc.nexifly.billing.financing;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SimulatedFinancingPartnerTest {

    private final FinancingProperties props = new FinancingProperties(true, new BigDecimal("1.50"), new BigDecimal("2.50"),
            new BigDecimal("100000"), new BigDecimal("50000"), new BigDecimal("20000"), BigDecimal.ZERO, false, "http://ret");
    private final SimulatedFinancingPartner partner = new SimulatedFinancingPartner(props);
    private final UUID buyer = UUID.randomUUID();

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void approvesWithinTheTierLimit() {
        FinancingPartnerPort.Decision d = partner.assess(buyer, "B", d("1000"), d("0"), false);
        assertThat(d.approved()).isTrue();
        assertThat(d.limit()).isEqualByComparingTo("50000");
        assertThat(d.available()).isEqualByComparingTo("50000");
        assertThat(d.reason()).isNull();
    }

    @Test
    void declinesAboveWhatIsLeftOfTheLimit() {
        FinancingPartnerPort.Decision d = partner.assess(buyer, "C", d("5000"), d("18000"), false);
        assertThat(d.approved()).isFalse();
        assertThat(d.reason()).isEqualTo("LIMIT_EXCEEDED");
        assertThat(d.available()).isEqualByComparingTo("2000");
        assertThat(partner.assess(buyer, "C", d("2000"), d("18000"), false).approved()).isTrue();
    }

    @Test
    void tierDAndUnknownTierAreNotEligibleAndOverdueBlocks() {
        assertThat(partner.assess(buyer, "D", d("1"), d("0"), false).reason()).isEqualTo("NOT_ELIGIBLE");
        assertThat(partner.assess(buyer, null, d("1"), d("0"), false).reason()).isEqualTo("NOT_ELIGIBLE");
        assertThat(partner.assess(buyer, "A", d("1"), d("0"), true).reason()).isEqualTo("OVERDUE_AGREEMENT");
        assertThat(partner.assess(buyer, "A", d("1"), d("200000"), false).available()).isEqualByComparingTo("0");
    }

    @Test
    void referencesAreDeterministicAndFeesFollowTheTerm() {
        UUID id = UUID.randomUUID();
        assertThat(partner.name()).isEqualTo("SIMULATED");
        assertThat(partner.disburse(id, buyer, d("1"))).isEqualTo(partner.disburse(id, buyer, d("2"))).startsWith("sim-pay-");
        assertThat(partner.collect(id, d("1"))).startsWith("sim-rcpt-");
        assertThat(props.feePct(14)).isEqualByComparingTo("1.50");
        assertThat(props.feePct(30)).isEqualByComparingTo("2.50");
    }
}
