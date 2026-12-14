package com.marianciuc.nexifly.orders.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.SagaStep;

/** T-ORD (BL-42 coverage gap): defaults and guards of the order aggregate entities, no Spring context. */
class OrderEntitiesTest {

    static final Instant AT = Instant.parse("2026-11-20T09:00:00Z");

    @Test
    void orderCanOnlyBeCreatedInAnInitialStatus() {
        assertThatThrownBy(() -> OrderEn.create(UUID.randomUUID(), "ZAM/1", OrderStatus.PAID, AT, "u", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("PAID");
        OrderEn o = OrderEn.create(UUID.randomUUID(), "ZAM/2", OrderStatus.SUBMITTED, AT, null, null);
        assertThat(o.getStatus()).isEqualTo(OrderStatus.SUBMITTED);
        assertThat(o.getCurrency()).isEqualTo("PLN");
    }

    @Test
    void cancelRecordsHistoryWithAnEmptyNoteWhenNoneIsGiven() {
        OrderEn o = OrderEn.create(UUID.randomUUID(), "ZAM/3", OrderStatus.SUBMITTED, AT, "u", "created");
        var change = o.cancel(AT, "u", "BUYER", "BUYER", "changed my mind", null);
        assertThat(change.to()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(o.getCancelReason()).isEqualTo("BUYER");
        assertThat(o.getHistory()).last().satisfies(h -> {
            assertThat(h.getNote()).isEmpty();
            assertThat(h.getFromStatus()).isEqualTo(OrderStatus.SUBMITTED);
        });
    }

    @Test
    void statusHistoryDefaultsChangedByToSystemAndNoteToEmpty() {
        var h = OrderStatusHistoryEn.of(null, null, OrderStatus.SUBMITTED, null, null, "R", AT);
        assertThat(h.getChangedBy()).isEqualTo("SYSTEM");
        assertThat(h.getNote()).isEmpty();
        var h2 = OrderStatusHistoryEn.of(null, OrderStatus.DRAFT, OrderStatus.SUBMITTED, "u-1", "n", null, AT);
        assertThat(h2.getChangedBy()).isEqualTo("u-1");
        assertThat(h2.getNote()).isEqualTo("n");
    }

    @Test
    void sagaCsvSetsIgnoreBlanksAndResolveCompensations() {
        OrderSagaEn s = OrderSagaEn.start(UUID.randomUUID(), SagaStep.values()[0], AT, AT);
        assertThat(s.expectedKinds()).containsExactly("GOODS", "TRANSPORT");
        assertThat(s.pending()).isEmpty();
        s.setPending(new LinkedHashSet<>(List.of("RELEASE", " ", "REFUND")));
        assertThat(s.pending()).containsExactly("RELEASE", "REFUND");
        assertThat(s.resolveCompensation("RELEASE")).isFalse();
        assertThat(s.resolveCompensation("REFUND")).isTrue();
        s.setPendingCompensations(null);
        assertThat(s.pending()).isEmpty();
        s.moveTo(SagaStep.values()[1], AT.plusSeconds(60), AT);
        assertThat(s.getAttempts()).isZero();
    }
}
