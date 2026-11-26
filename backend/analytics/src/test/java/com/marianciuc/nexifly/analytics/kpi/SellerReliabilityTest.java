package com.marianciuc.nexifly.analytics.kpi;

import com.marianciuc.nexifly.analytics.query.OrderRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SellerReliabilityTest {

    static OrderRow order(Boolean onTime, Boolean inFull, String cancelReason, boolean disputed) {
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        return new OrderRow(UUID.randomUUID(), "ZAM/1", UUID.randomUUID(), UUID.randomUUID(),
                cancelReason != null ? "CANCELLED" : "COMPLETED", new BigDecimal("100"), null, null, null, null, null,
                now, null, cancelReason == null ? now : null, cancelReason == null ? now : null,
                cancelReason != null ? now : null, cancelReason, onTime, inFull, null, disputed, null, 0, 0);
    }

    @Test
    void fewerThanFiveOrdersIsNew() {
        SellerReliability r = SellerReliability.of(List.of(order(true, true, null, false), order(true, true, null, false)));
        assertThat(r.score()).isNull();
        assertThat(r.rankingValue()).isEqualTo(70.0);
    }

    @Test
    void scoreFromWindow() {
        List<OrderRow> window = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            window.add(order(true, true, null, false));
        }
        window.add(order(false, true, null, true));          // late + disputed
        window.add(order(null, null, "OUT_OF_STOCK", false)); // seller-fault cancellation
        SellerReliability r = SellerReliability.of(window);
        assertThat(r.orders()).isEqualTo(10);
        assertThat(r.otifHits()).isEqualTo(8);
        assertThat(r.otifTotal()).isEqualTo(9);
        assertThat(r.cancels()).isEqualTo(1);
        assertThat(r.disputes()).isEqualTo(1);
        // 50*8/9 + 20*0.9 + 20*0.9 + 10*1 = 44.44 + 18 + 18 + 10 = 90.4
        assertThat(r.score()).isEqualTo(90.4);
    }

    @Test
    void buyerCancellationIsNotSellerFault() {
        SellerReliability r = SellerReliability.of(List.of(order(null, null, "BUYER", false),
                order(null, null, "PAYMENT_TIMEOUT", false)));
        assertThat(r.cancels()).isZero();
    }
}
