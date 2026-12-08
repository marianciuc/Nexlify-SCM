package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import org.junit.jupiter.api.Test;

class SettlementAmountsTest {

    @Test
    void rejectsExponentSignInnerSpaceAndTooManyDigits() {
        for (String raw : new String[] {"1e3", "0E-999999999", "-1", "1.001", "12345678901234", "1 000", "", null, "  ",
                "+5", "+1", "1,5", "1.", ".5", "\u0661\u0662", "1\u0663"}) {
            assertThatThrownBy(() -> SettlementAmounts.positive(raw, "amount")).as("positive " + raw)
                    .isInstanceOf(BadRequestException.class).hasMessageContaining("amount");
            assertThatThrownBy(() -> SettlementAmounts.nonNegative(raw, "opening")).as("nonNegative " + raw)
                    .isInstanceOf(BadRequestException.class).hasMessageContaining("opening");
        }
        for (String raw : new String[] {"1e3", "0E-999999999", "1.001", "12345678901234", "1 000", "", null, "--1", "-", ".5", "1.", "+1", "\u0661\u0662", "-12345678901234"}) {
            assertThatThrownBy(() -> SettlementAmounts.signed(raw, "delta")).as("signed " + raw)
                    .isInstanceOf(BadRequestException.class).hasMessageContaining("delta");
        }
    }

    @Test
    void acceptsPlainAmountsAndTrims() {
        assertThat(SettlementAmounts.positive(" 0.01 ", "amount")).isEqualTo(new BigDecimal("0.01"));
        assertThat(SettlementAmounts.positive("9999999999999.99", "amount")).isEqualTo(new BigDecimal("9999999999999.99"));
        BigDecimal whole = SettlementAmounts.positive("12", "amount");
        assertThat(whole).isEqualTo(new BigDecimal("12.00"));
        assertThat(whole.scale()).isEqualTo(2);
        assertThat(SettlementAmounts.positive("5.5", "amount")).isEqualTo(new BigDecimal("5.50"));
    }

    @Test
    void zeroRejectedForPositiveAcceptedForNonNegative() {
        assertThatThrownBy(() -> SettlementAmounts.positive("0", "amount")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> SettlementAmounts.positive("0.00", "amount")).isInstanceOf(BadRequestException.class);
        assertThat(SettlementAmounts.nonNegative("0", "opening")).isEqualTo(new BigDecimal("0.00"));
        assertThat(SettlementAmounts.nonNegative("0.00", "opening").signum()).isZero();
        assertThat(SettlementAmounts.nonNegative("7.25", "opening")).isEqualTo(new BigDecimal("7.25"));
    }

    @Test
    void signedAcceptsMinus() {
        assertThat(SettlementAmounts.signed("-246.00", "delta")).isEqualTo(new BigDecimal("-246.00"));
        assertThat(SettlementAmounts.signed("246", "delta")).isEqualTo(new BigDecimal("246.00"));
        assertThat(SettlementAmounts.signed(" -0.5 ", "delta")).isEqualTo(new BigDecimal("-0.50"));
        assertThat(SettlementAmounts.signed("0", "delta").signum()).isZero();
    }

    @Test
    void reasonBlankOrLongerThan255Rejected() {
        assertThat(SettlementAmounts.reason("  wrong amount  ")).isEqualTo("wrong amount");
        assertThat(SettlementAmounts.reason("x".repeat(255))).hasSize(255);
        assertThatThrownBy(() -> SettlementAmounts.reason(null)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("reason");
        assertThatThrownBy(() -> SettlementAmounts.reason("   ")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> SettlementAmounts.reason("x".repeat(256))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> SettlementAmounts.reason(" " + "x".repeat(256))).isInstanceOf(BadRequestException.class);
    }
}
