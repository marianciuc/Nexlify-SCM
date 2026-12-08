package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class SettlementCsvTest {

    @Test
    void formulaCellsAreNeutralisedEvenAfterLeadingBlanks() {
        assertThat(SettlementCsv.field("=1+1")).isEqualTo("'=1+1");
        assertThat(SettlementCsv.field(" =HYPERLINK(1)")).isEqualTo("' =HYPERLINK(1)");
        assertThat(SettlementCsv.field("   +48")).isEqualTo("'   +48");
        assertThat(SettlementCsv.field("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(SettlementCsv.field("\tx")).isEqualTo("'\tx");
        assertThat(SettlementCsv.field("\rx")).isEqualTo("\"'\rx\"");
        assertThat(SettlementCsv.field("   ")).isEqualTo("   ");
        assertThat(SettlementCsv.field("1230.00")).isEqualTo("1230.00");
        assertThat(SettlementCsv.field("Firma A-B")).isEqualTo("Firma A-B");
    }

    @Test
    void negativeDecimalsStayNumbersButTextStartingWithMinusIsGuarded() {
        assertThat(SettlementCsv.field("-246.00")).isEqualTo("-246.00");
        assertThat(SettlementCsv.field("-5")).isEqualTo("-5");
        assertThat(SettlementCsv.field("-cmd|' /C calc'!A0")).isEqualTo("'-cmd|' /C calc'!A0");
        assertThat(SettlementCsv.field("-1+2")).isEqualTo("'-1+2");
        assertThat(SettlementCsv.field("-246.00 ")).isEqualTo("'-246.00 ");
        assertThat(SettlementCsv.field("--1")).isEqualTo("'--1");
        assertThat(SettlementCsv.field("+246.00")).isEqualTo("'+246.00");
    }

    @Test
    void quotesBomSemicolonsAndCrlf() {
        byte[] out = SettlementCsv.write(List.of("a", "b"), List.of(Arrays.asList("x;y", null), List.of("\"q\"", "")));
        assertThat(new String(out, StandardCharsets.UTF_8)).isEqualTo("﻿a;b\r\n\"x;y\";\r\n\"\"\"q\"\"\";\r\n");
    }
}
