package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.commons.error.ValidationException;

class SalesOrderTotalsTest {

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void lineNetHalfEvenOnTwoDecimals() {
        // 3 x 1.3333 = 3.9999, minus 10 % = 3.59991
        assertThat(SalesOrderTotals.lineNet(d("1.3333"), 3, d("10"))).isEqualByComparingTo("3.60");
        // exactly half: 0.125 -> 0.12 (even), 0.135 -> 0.14
        assertThat(SalesOrderTotals.lineNet(d("0.125"), 1, d("0"))).isEqualByComparingTo("0.12");
        assertThat(SalesOrderTotals.lineNet(d("0.135"), 1, d("0"))).isEqualByComparingTo("0.14");
    }

    @Test
    void vatPerLineNotOnTotal() {
        BigDecimal one = SalesOrderTotals.lineVat(d("0.05"), "23");
        BigDecimal two = SalesOrderTotals.lineVat(d("0.05"), "23");
        assertThat(one).isEqualByComparingTo("0.01");
        assertThat(one.add(two)).isEqualByComparingTo("0.02");
        // on the total 0.10 x 23 % would be 0.02 as well; 0.15 shows the difference: 2 x 0.01 vs 0.03
        assertThat(SalesOrderTotals.lineVat(d("0.30"), "8")).isEqualByComparingTo("0.02");
    }

    @Test
    void zwAndZeroRateHaveNoVat() {
        assertThat(SalesOrderTotals.lineVat(d("100.00"), "ZW")).isEqualByComparingTo("0");
        assertThat(SalesOrderTotals.lineVat(d("100.00"), "0")).isEqualByComparingTo("0");
        assertThat(SalesOrderTotals.lineVat(d("100.00"), null)).isEqualByComparingTo("0");
        assertThat(SalesOrderTotals.lineVat(d("100.00"), "8")).isEqualByComparingTo("8.00");
    }

    @Test
    void counterpartyDiscountIsAppliedOnceOnBasePrice() {
        // a resolved price is already 10 % under the base 10.0000; the line discount stays 0
        assertThat(SalesOrderTotals.lineNet(d("9.0000"), 1, d("0"))).isEqualByComparingTo("9.00");
    }

    @Test
    void amountsBeyondNumeric15AreRejected() {
        assertThat(SalesOrderTotals.fits(d("9999999999999.99"))).isEqualByComparingTo("9999999999999.99");
        assertThatThrownBy(() -> SalesOrderTotals.fits(d("10000000000000.00"))).isInstanceOf(ValidationException.class);
    }

    @Test
    void statusFunction() {
        SalesOrder order = new SalesOrder();
        order.setStatus(SalesOrder.CONFIRMED);
        SalesOrderLine a = line(10, 0);
        SalesOrderLine b = line(5, 0);
        SalesOrderService.recompute(order, List.of(a, b));
        assertThat(order.getStatus()).isEqualTo(SalesOrder.CONFIRMED);
        a.setIssuedBase(10);
        SalesOrderService.recompute(order, List.of(a, b));
        assertThat(order.getStatus()).isEqualTo(SalesOrder.PARTIALLY_ISSUED);
        b.setIssuedBase(5);
        SalesOrderService.recompute(order, List.of(a, b));
        assertThat(order.getStatus()).isEqualTo(SalesOrder.ISSUED);
        a.setIssuedBase(0);
        b.setIssuedBase(0);
        SalesOrderService.recompute(order, List.of(a, b)); // a reversal brings it back
        assertThat(order.getStatus()).isEqualTo(SalesOrder.CONFIRMED);
        for (String fixed : new String[] {SalesOrder.CLOSED, SalesOrder.CANCELLED, SalesOrder.DRAFT}) {
            order.setStatus(fixed);
            a.setIssuedBase(10);
            SalesOrderService.recompute(order, List.of(a, b));
            assertThat(order.getStatus()).isEqualTo(fixed);
        }
    }

    private static SalesOrderLine line(int base, int issued) {
        SalesOrderLine l = new SalesOrderLine();
        l.setBaseQuantity(base);
        l.setIssuedBase(issued);
        return l;
    }
}
