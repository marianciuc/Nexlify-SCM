package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class PurchaseOrderRecomputeTest {

    private static PurchaseOrderLine line(int ordered, int received) {
        PurchaseOrderLine l = new PurchaseOrderLine();
        l.setBaseQuantity(ordered);
        l.setReceivedBase(received);
        return l;
    }

    private static String after(String status, PurchaseOrderLine... lines) {
        PurchaseOrder o = new PurchaseOrder();
        o.setStatus(status);
        PurchaseOrderService.recompute(o, List.of(lines));
        return o.getStatus();
    }

    @Test
    void statusFollowsReceivedQuantities() {
        assertThat(after("SENT", line(5, 0), line(3, 0))).isEqualTo("SENT");
        assertThat(after("SENT", line(5, 5), line(3, 0))).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(after("SENT", line(5, 2))).isEqualTo("PARTIALLY_RECEIVED");
        assertThat(after("PARTIALLY_RECEIVED", line(5, 5), line(3, 3))).isEqualTo("RECEIVED");
        assertThat(after("PARTIALLY_RECEIVED", line(5, 9), line(3, 3))).isEqualTo("RECEIVED"); // over-receipt
        assertThat(after("RECEIVED", line(5, 0), line(3, 0))).isEqualTo("SENT"); // everything reversed
        assertThat(after("RECEIVED", line(5, 4), line(3, 3))).isEqualTo("PARTIALLY_RECEIVED");
    }

    @Test
    void closedCancelledAndDraftStayAsTheyAre() {
        for (String s : new String[] {"CLOSED", "CANCELLED", "DRAFT"}) {
            assertThat(after(s, line(5, 5))).isEqualTo(s);
            assertThat(after(s, line(5, 0))).isEqualTo(s);
        }
    }
}
