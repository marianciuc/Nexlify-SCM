package com.marianciuc.nexifly.orders.order;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.orders.domain.OrderStatus;

/**
 * Server-side bounds of {@code GET /api/v1/orders} (note 08 §6 {@code ?role=&status=&page=}; NFR-001 / PERF-API).
 * The frontend hooks expect a bare array, so the shape stays {@code T[]} and the bounds are query parameters:
 * {@code page} (0-based), {@code size} (default {@value #DEFAULT_SIZE}, at most {@value #MAX_SIZE}), {@code status}
 * (comma list) and a {@code placedAt} window {@code from}/{@code to} (ISO dates, Europe/Warsaw, inclusive; default
 * the last {@value #DEFAULT_WINDOW_DAYS} days). Newest first, so page 0 is what the screens show; no count query.
 */
public record OrderListQuery(int page, int size, Set<OrderStatus> statuses, Instant from, Instant to) {

    public static final int DEFAULT_SIZE = 100;
    public static final int MAX_SIZE = 200;
    public static final int DEFAULT_WINDOW_DAYS = 365;

    public static OrderListQuery of(Integer page, Integer size, String status, LocalDate from, LocalDate to, Clock clock) {
        int p = page == null ? 0 : page;
        int s = size == null ? DEFAULT_SIZE : size;
        if (p < 0 || s < 1 || s > MAX_SIZE) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED,
                    "page must be ≥ 0 and size in 1.." + MAX_SIZE + " (got page=" + p + ", size=" + s + ")");
        }
        Instant now = clock.instant();
        Instant start = from == null ? now.minus(Duration.ofDays(DEFAULT_WINDOW_DAYS))
                : from.atStartOfDay(NexlifyTime.ZONE).toInstant();
        // open end: the default also covers orders placed a moment after "now" on another node
        Instant end = to == null ? now.plus(Duration.ofDays(1)) : to.plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant();
        if (!start.isBefore(end)) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "from must not be after to");
        }
        return new OrderListQuery(p, s, statuses(status), start, end);
    }

    static Set<OrderStatus> statuses(String csv) {
        if (csv == null || csv.isBlank()) {
            return EnumSet.allOf(OrderStatus.class);
        }
        EnumSet<OrderStatus> out = EnumSet.noneOf(OrderStatus.class);
        for (String raw : csv.split(",")) {
            String v = raw.trim().toUpperCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            try {
                out.add(OrderStatus.valueOf(v));
            } catch (IllegalArgumentException e) {
                throw new ValidationException(ErrorCodes.VALIDATION_FAILED,
                        "Unknown order status '" + raw.trim() + "', expected one of " + Arrays.toString(OrderStatus.values()));
            }
        }
        return out.isEmpty() ? EnumSet.allOf(OrderStatus.class) : out;
    }

    public Pageable pageable() {
        return PageRequest.of(page, size);
    }
}
