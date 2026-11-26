package com.marianciuc.nexifly.billing.credit;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Vault 36 §2 formula and the "Pomorze Bud" worked example. */
class BuyerCreditScorerTest {

    @Test
    void pomorzeBudExampleIsTierB() {
        BuyerCreditScorer.Score s = BuyerCreditScorer.score(new BuyerCreditScorer.Input("MEDIUM", 40, 0, 1, 9,
                new BigDecimal("6076.80"), new BigDecimal("7200.00")));
        assertThat(s.score()).isEqualByComparingTo("47.88");
        assertThat(s.tier()).isEqualTo("B");
        assertThat(s.paymentWindowHours()).isEqualTo(48);
    }

    @Test
    void establishedCleanBuyerIsTierA_butNewCompanyIsCappedAtB() {
        BuyerCreditScorer.Input clean = new BuyerCreditScorer.Input("LOW", 400, 0, 0, 10, BigDecimal.ZERO, new BigDecimal("10000"));
        assertThat(BuyerCreditScorer.score(clean).tier()).isEqualTo("A");
        BuyerCreditScorer.Input young = new BuyerCreditScorer.Input("LOW", 175, 0, 0, 10, BigDecimal.ZERO, new BigDecimal("10000"));
        assertThat(BuyerCreditScorer.score(young).tier()).isEqualTo("A");
        BuyerCreditScorer.Input brandNew = new BuyerCreditScorer.Input("LOW", 10, 0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(BuyerCreditScorer.score(brandNew).tier()).isEqualTo("B"); // 23.6 would be A, floor for < 30 days
    }

    @Test
    void riskyBuyerIsTierDWith24hWindow() {
        BuyerCreditScorer.Score s = BuyerCreditScorer.score(new BuyerCreditScorer.Input("HIGH", 20, 3, 2, 3,
                new BigDecimal("20000"), new BigDecimal("1000")));
        assertThat(s.tier()).isEqualTo("D");
        assertThat(s.paymentWindowHours()).isEqualTo(24);
    }
}
