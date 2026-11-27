package com.marianciuc.nexifly.analytics.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.analytics.query.FactsDao;
import com.marianciuc.nexifly.analytics.query.OrderRow;

/** Test builder for {@link OrderRow} plus a range-filtering fake of the {@link FactsDao} order queries. */
final class Orders {

    private UUID orderId = UUID.randomUUID();
    private String number;
    private UUID buyer;
    private UUID seller;
    private String status = "SUBMITTED";
    private BigDecimal goods = BigDecimal.ZERO;
    private BigDecimal delivery;
    private BigDecimal solo;
    private Instant submittedAt;
    private Instant deliveredAt;
    private Instant cancelledAt;
    private String cancelReason;
    private Boolean onTime;
    private Boolean inFull;
    private boolean disputed;
    private Boolean disputeUpheld;
    private int pickupFailures;
    private int pickups;

    static Orders order(Instant submittedAt) {
        Orders b = new Orders();
        b.submittedAt = submittedAt;
        return b;
    }

    Orders number(String v) { number = v; return this; }
    Orders buyer(UUID v) { buyer = v; return this; }
    Orders seller(UUID v) { seller = v; return this; }
    Orders status(String v) { status = v; return this; }
    Orders goods(long v) { goods = BigDecimal.valueOf(v); return this; }
    Orders noGoods() { goods = null; return this; }
    Orders delivery(long v) { delivery = BigDecimal.valueOf(v); return this; }
    Orders solo(long v) { solo = BigDecimal.valueOf(v); return this; }
    Orders delivered(Instant at) { deliveredAt = at; status = "DELIVERED"; return this; }
    Orders otif(Boolean time, Boolean full) { onTime = time; inFull = full; return this; }
    Orders cancelled(Instant at, String reason) { cancelledAt = at; cancelReason = reason; status = "CANCELLED"; return this; }
    Orders disputed(Boolean upheld) { disputed = true; disputeUpheld = upheld; return this; }
    Orders pickups(int total, int failed) { pickups = total; pickupFailures = failed; return this; }

    OrderRow build() {
        return new OrderRow(orderId, number, buyer, seller, status, goods, delivery, solo, null, null, null,
                submittedAt, null, deliveredAt, null, cancelledAt, cancelReason, onTime, inFull, null, disputed,
                disputeUpheld, pickupFailures, pickups);
    }

    /** {@code ordersSubmitted / ordersByBuyer / ordersBySeller} answer from {@code all} by submission time. */
    static void fake(FactsDao facts, List<OrderRow> all) {
        when(facts.ordersSubmitted(any(), any())).thenAnswer(inv -> in(all, inv.getArgument(0), inv.getArgument(1)));
        when(facts.ordersByBuyer(any(), any(), any())).thenAnswer(inv -> in(all, inv.getArgument(1), inv.getArgument(2))
                .stream().filter(o -> inv.getArgument(0).equals(o.buyerId())).toList());
        when(facts.ordersBySeller(any(), any(), any())).thenAnswer(inv -> in(all, inv.getArgument(1), inv.getArgument(2))
                .stream().filter(o -> inv.getArgument(0).equals(o.sellerId())).toList());
    }

    private static List<OrderRow> in(List<OrderRow> all, Instant from, Instant to) {
        return all.stream().filter(o -> !o.submittedAt().isBefore(from) && o.submittedAt().isBefore(to)).toList();
    }

    private Orders() {
    }
}
