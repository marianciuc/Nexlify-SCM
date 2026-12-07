package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SettlementNumbersTest {

    @Test
    void formats() {
        assertThat(SettlementNumbers.format("KP/K1", 2026, 1, SettlementNumbers.KP_WIDTH)).isEqualTo("KP/K1/2026/0001");
        assertThat(SettlementNumbers.format("KW/K1", 2026, 12, SettlementNumbers.KW_WIDTH)).isEqualTo("KW/K1/2026/0012");
        assertThat(SettlementNumbers.format("RK/K1", 2026, 1, SettlementNumbers.RK_WIDTH)).isEqualTo("RK/K1/2026/001");
        assertThat(SettlementNumbers.format("PB", 2026, 1, SettlementNumbers.PB_WIDTH)).isEqualTo("PB/2026/00001");
        assertThat(SettlementNumbers.format("PB", 2027, 123456, SettlementNumbers.PB_WIDTH)).isEqualTo("PB/2027/123456");
    }

    @Test
    void seriesNames() {
        assertThat(SettlementNumbers.kp("K1")).isEqualTo("KP/K1");
        assertThat(SettlementNumbers.kw("K1")).isEqualTo("KW/K1");
        assertThat(SettlementNumbers.rk("K1")).isEqualTo("RK/K1");
        assertThat(SettlementNumbers.PB).isEqualTo("PB");
    }
}
