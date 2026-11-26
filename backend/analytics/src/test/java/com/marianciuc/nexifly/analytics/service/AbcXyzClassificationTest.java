package com.marianciuc.nexifly.analytics.service;

import com.marianciuc.nexifly.analytics.query.LineRow;
import com.marianciuc.nexifly.analytics.web.Dto;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** T-AN-04: ABC/XYZ on synthetic data with a known answer. */
class AbcXyzClassificationTest {

    @Test
    void classifiesByRevenueShareAndWeeklyVariability() {
        Instant now = Instant.parse("2026-11-26T12:00:00Z");
        List<LineRow> lines = new ArrayList<>();
        Map<UUID, Instant> placed = new HashMap<>();
        for (int week = 0; week < 13; week++) {
            UUID order = UUID.randomUUID();
            placed.put(order, now.minus(Duration.ofDays(week * 7L + 1)));
            // stable top seller: 10 units/week at 80 -> 10 400
            lines.add(line(order, "stable", 10, 80));
            // erratic: 30 units every 4th week only at 10 -> 1 200
            if (week % 4 == 0) {
                lines.add(line(order, "erratic", 30, 10));
            }
            // medium: alternating 4/10 units at 10 -> 880, CV ~0.44
            lines.add(line(order, "medium", week % 2 == 0 ? 4 : 10, 10));
        }
        List<Dto.AbcProduct> products = SellerAnalyticsService.classify(lines, placed, now);
        assertThat(products).extracting(Dto.AbcProduct::offerId).containsExactly("stable", "erratic", "medium");
        Dto.AbcProduct stable = products.get(0);
        assertThat(stable.abc()).isEqualTo("A");
        assertThat(stable.xyz()).isEqualTo("X");
        assertThat(stable.cvPct()).isZero();
        assertThat(stable.revenue90d()).isEqualTo("10400.00");
        assertThat(products.get(1).xyz()).isEqualTo("Z");
        assertThat(products.get(2).xyz()).isEqualTo("Y");
        assertThat(products.get(2).cvPct()).isEqualTo(44);
        // cumulative share before: 0 -> A, 0.833 -> B, 0.929 -> B
        assertThat(products.get(1).abc()).isEqualTo("B");
        assertThat(products.get(2).abc()).isEqualTo("B");
    }

    private static LineRow line(UUID order, String offer, int qty, int price) {
        return new LineRow(order, offer, offer, null, null, offer, null, null, BigDecimal.valueOf(qty), "szt.",
                BigDecimal.valueOf(price), BigDecimal.valueOf((long) qty * price), null);
    }
}
