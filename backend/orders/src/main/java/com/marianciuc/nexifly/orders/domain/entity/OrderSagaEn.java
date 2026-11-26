package com.marianciuc.nexifly.orders.domain.entity;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.orders.domain.SagaStep;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Saga state of one order (note 08 §9 {@code order_saga}). */
@Entity
@Table(name = "order_saga")
@Getter
@Setter
@NoArgsConstructor
public class OrderSagaEn {
    @Id
    private UUID orderId;
    @Enumerated(EnumType.STRING)
    private SagaStep step;
    private Instant deadlineAt;
    private int attempts;
    /** Comma separated invoice kinds the INVOICING step waits for. */
    private String expectedInvoiceKinds;
    /** Comma separated compensations still unanswered: RELEASE, INVOICES, REFUND, SHIPMENTS. */
    private String pendingCompensations;
    private UUID lastEventId;
    @Version
    private long version;
    private Instant updatedAt;

    public static OrderSagaEn start(UUID orderId, SagaStep step, Instant deadline, Instant now) {
        OrderSagaEn s = new OrderSagaEn();
        s.orderId = orderId;
        s.step = step;
        s.deadlineAt = deadline;
        s.attempts = 0;
        s.expectedInvoiceKinds = "GOODS,TRANSPORT";
        s.pendingCompensations = "";
        s.updatedAt = now;
        return s;
    }

    public void moveTo(SagaStep next, Instant deadline, Instant now) {
        step = next;
        deadlineAt = deadline;
        attempts = 0;
        updatedAt = now;
    }

    public Set<String> expectedKinds() {
        return split(expectedInvoiceKinds);
    }

    public Set<String> pending() {
        return split(pendingCompensations);
    }

    public void setPending(Set<String> values) {
        pendingCompensations = String.join(",", values);
    }

    /** @return true when nothing is pending any more */
    public boolean resolveCompensation(String kind) {
        Set<String> p = pending();
        p.remove(kind);
        setPending(p);
        return p.isEmpty();
    }

    private static Set<String> split(String csv) {
        if (csv == null || csv.isBlank()) {
            return new LinkedHashSet<>();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(v -> !v.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
