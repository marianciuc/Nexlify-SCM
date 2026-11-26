package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.orders.domain.OrderStatus;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "order_status_history")
@Getter
@Setter
@NoArgsConstructor
public class OrderStatusHistoryEn {
    @Id
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private OrderEn order;
    @Enumerated(EnumType.STRING)
    private OrderStatus fromStatus;
    @Enumerated(EnumType.STRING)
    private OrderStatus toStatus;
    private String changedBy;
    private String note;
    private String reason;
    private Instant changedAt;

    static OrderStatusHistoryEn of(OrderEn order, OrderStatus from, OrderStatus to, String by, String note,
                                   String reason, Instant at) {
        OrderStatusHistoryEn h = new OrderStatusHistoryEn();
        h.id = UUID.randomUUID();
        h.order = order;
        h.fromStatus = from;
        h.toStatus = to;
        h.changedBy = by == null ? "SYSTEM" : by;
        h.note = note == null ? "" : note;
        h.reason = reason;
        h.changedAt = at;
        return h;
    }
}
