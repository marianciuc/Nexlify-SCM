package com.marianciuc.nexifly.orders.domain;

import static com.marianciuc.nexifly.orders.domain.OrderStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.marianciuc.nexifly.commons.error.ConflictException;

/** T-ORD-01: the 17 transitions of note 08 §3 are allowed, every other pair is rejected with 409. */
class OrderFsmTest {

    record T(OrderStatus from, OrderStatus to) {
    }

    static final Set<T> ALLOWED = Set.of(
            new T(DRAFT, SUBMITTED), new T(DRAFT, CANCELLED),
            new T(SUBMITTED, RESERVED), new T(SUBMITTED, CANCELLED_OUT_OF_STOCK), new T(SUBMITTED, CANCELLED),
            new T(RESERVED, AWAITING_PAYMENT), new T(RESERVED, CANCELLED),
            new T(AWAITING_PAYMENT, PAID), new T(AWAITING_PAYMENT, PAYMENT_FAILED), new T(AWAITING_PAYMENT, CANCELLED),
            new T(PAYMENT_FAILED, AWAITING_PAYMENT), new T(PAYMENT_FAILED, CANCELLED),
            new T(PAID, IN_PROCESSING), new T(PAID, CANCELLED),
            new T(IN_PROCESSING, SHIPPED), new T(IN_PROCESSING, CANCELLED),
            new T(SHIPPED, DELIVERED), new T(SHIPPED, DISPUTED),
            new T(DELIVERED, COMPLETED), new T(DELIVERED, DISPUTED),
            new T(DISPUTED, COMPLETED), new T(DISPUTED, CANCELLED));

    static Stream<Arguments> allPairs() {
        List<Arguments> args = new ArrayList<>();
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                args.add(Arguments.of(from, to, ALLOWED.contains(new T(from, to))));
            }
        }
        return args.stream();
    }

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @MethodSource("allPairs")
    void everyPairMatchesTheSpec(OrderStatus from, OrderStatus to, boolean allowed) {
        assertThat(OrderFsm.canTransition(from, to)).isEqualTo(allowed);
        if (allowed) {
            OrderFsm.check(from, to);
        } else {
            assertThatThrownBy(() -> OrderFsm.check(from, to))
                    .isInstanceOf(ConflictException.class)
                    .satisfies(e -> assertThat(((ConflictException) e).getCode()).isEqualTo("ORDER_INVALID_TRANSITION"));
        }
    }

    @Test
    void defectsF01AreForbidden() {
        // vault note 26 §3: the old saga tried RESERVED→PAID and PAID→SHIPPED
        assertThat(OrderFsm.canTransition(RESERVED, PAID)).isFalse();
        assertThat(OrderFsm.canTransition(PAID, SHIPPED)).isFalse();
    }

    @Test
    void terminalStatesHaveNoExit() {
        for (OrderStatus terminal : List.of(CANCELLED, CANCELLED_OUT_OF_STOCK, COMPLETED)) {
            assertThat(OrderFsm.allowedFrom(terminal)).isEmpty();
            assertThat(terminal.isTerminal()).isTrue();
        }
    }

    @Test
    void ordersStartOnlyInDraftOrSubmitted() {
        assertThat(OrderFsm.INITIAL).containsExactlyInAnyOrder(DRAFT, SUBMITTED);
    }
}
