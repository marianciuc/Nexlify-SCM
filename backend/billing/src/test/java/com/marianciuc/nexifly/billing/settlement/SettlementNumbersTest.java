package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    void rejectsSeriesYearAndWidthOutOfRange() {
        SettlementNumbers n = new SettlementNumbers(null);
        java.util.UUID c = java.util.UUID.randomUUID();
        assertThatThrownBy(() -> n.next(c, "X".repeat(17), 2026, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> n.next(c, " ", 2026, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> n.next(c, null, 2026, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> n.next(c, "PB", 1, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> n.next(c, "PB", 10000, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> n.next(c, "PB", 2026, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void seriesNames() {
        assertThat(SettlementNumbers.kp("K1")).isEqualTo("KP/K1");
        assertThat(SettlementNumbers.kw("K1")).isEqualTo("KW/K1");
        assertThat(SettlementNumbers.rk("K1")).isEqualTo("RK/K1");
        assertThat(SettlementNumbers.PB).isEqualTo("PB");
    }
}
