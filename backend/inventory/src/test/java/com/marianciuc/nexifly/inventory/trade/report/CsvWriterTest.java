package com.marianciuc.nexifly.inventory.trade.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class CsvWriterTest {

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void startsWithBomAndUsesSemicolon() {
        byte[] out = CsvWriter.write(List.of("label", "quantity", "revenueNet"),
                List.of(List.of("Alfa", 3L, new BigDecimal("12.50"))));
        assertThat(Arrays.copyOf(out, 3)).containsExactly((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        assertThat(text(out)).isEqualTo("﻿label;quantity;revenueNet\r\nAlfa;3;12.50\r\n");
    }

    @Test
    void quotesFieldsWithSemicolonQuoteAndNewline() {
        byte[] out = CsvWriter.write(List.of("a"), List.of(List.of("x;y"), List.of("say \"hi\""), List.of("l1\nl2")));
        assertThat(text(out)).isEqualTo("﻿a\r\n\"x;y\"\r\n\"say \"\"hi\"\"\"\r\n\"l1\nl2\"\r\n");
    }

    @Test
    void polishLettersSurvive() {
        byte[] out = CsvWriter.write(List.of("label"), List.of(List.of("Zażółć gęślą jaźń — ŁÓDŹ")));
        assertThat(text(out)).contains("Zażółć gęślą jaźń — ŁÓDŹ");
    }

    @Test
    void formulaLikeTextIsNeutralised() {
        for (String start : new String[] {"=", "+", "-", "@", "\t", "\r"}) {
            String field = CsvWriter.field(start + "SUM(A1)");
            assertThat(field).as(start).contains("'" + start + "SUM(A1)");
        }
        assertThat(CsvWriter.field("Alfa -1")).isEqualTo("Alfa -1");
        // numbers are plain numbers, a negative one is not a formula
        assertThat(CsvWriter.field(new BigDecimal("-5.00"))).isEqualTo("-5.00");
        assertThat(CsvWriter.field(-3L)).isEqualTo("-3");
        assertThat(CsvWriter.field(null)).isEmpty();
        assertThat(CsvWriter.field(new BigDecimal("1E+3"))).isEqualTo("1000");
    }
}
