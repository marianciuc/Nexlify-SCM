package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.HistoryWeek;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSales;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Sales card of one product on every plan: weekly sales by channel, velocities, revenue. */
class ProductSalesIT extends ForecastServiceItBase {

    @Autowired
    ProductSalesService service;

    void marketLine(UUID seller, Instant submittedAt, String offer, int qty, String lineNet) {
        UUID order = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO order_facts (order_id, seller_company_id, buyer_company_id, status, submitted_at)
                VALUES (?, ?, ?, 'PAID', ?)""", order, seller, UUID.randomUUID(), Timestamp.from(submittedAt));
        jdbc.update("""
                INSERT INTO order_line_facts (order_id, line_key, offer_id, quantity, line_net)
                VALUES (?, 'l0', ?, ?, ?::numeric)""", order, offer, qty, lineNet);
    }

    @Test
    void weeksChannelsVelocitiesAndRevenue() {
        sale(A, P1, midWeek(AS_OF_WEEK), 4);                  // direct, revenue 40.00
        marketLine(A, midWeek(AS_OF_WEEK), P1.toString(), 6, "90.00");
        sale(A, P1, midWeek(AS_OF_WEEK.minusWeeks(2)), 8);    // revenue 80.00
        sale(A, P1, midWeek(AS_OF_WEEK.plusWeeks(1)), 100);   // the running week does not count

        ProductSales s = service.sales(A, P1, 8);

        assertThat(s.productId()).isEqualTo(P1.toString());
        assertThat(s.weeks()).hasSize(8);
        assertThat(s.weeks().get(7)).isEqualTo(new HistoryWeek("2026-11-30", 4, 6));
        assertThat(s.weeks().get(5)).isEqualTo(new HistoryWeek("2026-11-16", 8, 0));
        assertThat(s.weeks().get(0).week()).isEqualTo("2026-10-12");
        assertThat(s.weeks().get(6)).isEqualTo(new HistoryWeek("2026-11-23", 0, 0));
        assertThat(s.velocity4w()).isEqualTo(4.5);      // (10 + 8) / 4
        assertThat(s.velocity13w()).isEqualTo(1.38);    // 18 / 13
        assertThat(s.velocity52w()).isEqualTo(0.35);    // 18 / 52
        assertThat(s.trend()).isEqualTo(2.25);          // 4.5 / 1.3846 - 1
        assertThat(s.revenueNet()).isEqualTo("210.00"); // within the 8 weeks: 40 + 90 + 80
        assertThat(s.lastSaleAt()).isNotNull();
    }

    @Test
    void unknownOrForeignProductIs404AndWeeksAreChecked() {
        sale(A, P1, midWeek(AS_OF_WEEK), 4);
        for (Runnable bad : new Runnable[] {() -> service.sales(B, P1, 52), () -> service.sales(A, P2, 52)}) {
            assertThatThrownBy(bad::run).isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.NOT_FOUND);
        }
        for (int weeks : new int[] {3, 157, 0}) {
            assertThatThrownBy(() -> service.sales(A, P1, weeks)).isInstanceOf(DomainException.class)
                    .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.VALIDATION_FAILED);
        }
        assertThat(service.sales(A, P1, 4).weeks()).hasSize(4);
        assertThat(service.sales(A, P1, 156).weeks()).hasSize(156);
    }

    @Test
    void knownProductWithoutSalesInTheWindowIsAllZero() {
        productDim(A, P2);
        ProductSales s = service.sales(A, P2, 12);
        assertThat(s.weeks()).hasSize(12).allMatch(w -> w.direct() == 0 && w.market() == 0);
        assertThat(s.trend()).isNull();
        assertThat(s.lastSaleAt()).isNull();
        assertThat(s.revenueNet()).isEqualTo("0.00");
    }
}
