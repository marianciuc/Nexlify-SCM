package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class PaymentWarningsTest {

    private static final BigDecimal LIMIT = new BigDecimal("15000.00");

    private static BigDecimal a(String v) {
        return new BigDecimal(v);
    }

    @Test
    void cashLimitStrictlyAbove() {
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("15000.00"), List.of(), false, LIMIT)).isEmpty();
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("15000.01"), List.of(), false, LIMIT))
                .containsExactly(PaymentWarnings.CASH_LIMIT);
        assertThat(PaymentWarnings.of(PaymentMethod.BANK_TRANSFER, true, a("99999.00"), List.of(), false, LIMIT)).isEmpty();
        assertThat(PaymentWarnings.of(PaymentMethod.CARD, true, a("99999.00"), List.of(), false, LIMIT)).isEmpty();
    }

    @Test
    void noNipNoCashLimit() {
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, false, a("20000.00"), List.of(a("30000.00")), false, LIMIT))
                .isEmpty();
    }

    @Test
    void offWhenNotConfigured() {
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("20000.00"), List.of(), false, null)).isEmpty();
    }

    @Test
    void targetPayableAboveLimitWarnsForSmallPayment() {
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("100.00"), List.of(a("1.00"), a("15000.01")), false,
                LIMIT)).containsExactly(PaymentWarnings.CASH_LIMIT);
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("100.00"), List.of(a("15000.00")), false, LIMIT))
                .isEmpty();
    }

    @Test
    void splitPaymentWarnsUnlessTransfer() {
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, false, a("10.00"), List.of(), true, LIMIT))
                .containsExactly(PaymentWarnings.SPLIT_PAYMENT);
        assertThat(PaymentWarnings.of(PaymentMethod.CARD, false, a("10.00"), List.of(), true, LIMIT))
                .containsExactly(PaymentWarnings.SPLIT_PAYMENT);
        assertThat(PaymentWarnings.of(PaymentMethod.BANK_TRANSFER, true, a("10.00"), List.of(), true, LIMIT)).isEmpty();
        assertThat(PaymentWarnings.of(PaymentMethod.CASH, true, a("20000.00"), List.of(), true, LIMIT))
                .containsExactly(PaymentWarnings.CASH_LIMIT, PaymentWarnings.SPLIT_PAYMENT);
    }
}
