package com.marianciuc.nexifly.billing.settlement.report;

import java.util.List;

/** The aging buckets of spec §5.11.3 by days overdue; advances and non-items are never put into one. */
public final class AgingBuckets {

    public static final String NOT_DUE = "NOT_DUE";
    public static final String D1_30 = "D1_30";
    public static final String D31_60 = "D31_60";
    public static final String D61_90 = "D61_90";
    public static final String D90_PLUS = "D90_PLUS";

    /** In display order. */
    public static final List<String> BUCKETS = List.of(NOT_DUE, D1_30, D31_60, D61_90, D90_PLUS);

    private AgingBuckets() {
    }

    /** {@code null} (not aged) counts as not due. */
    public static String of(Integer daysOverdue) {
        int d = daysOverdue == null ? 0 : daysOverdue;
        if (d <= 0) {
            return NOT_DUE;
        }
        if (d <= 30) {
            return D1_30;
        }
        if (d <= 60) {
            return D31_60;
        }
        return d <= 90 ? D61_90 : D90_PLUS;
    }

    public static boolean isBucket(String value) {
        return value != null && BUCKETS.contains(value);
    }

    /** Inclusive range of days overdue of a known bucket, for SQL filters. */
    public static int[] range(String bucket) {
        return switch (bucket) {
            case NOT_DUE -> new int[] {Integer.MIN_VALUE, 0};
            case D1_30 -> new int[] {1, 30};
            case D31_60 -> new int[] {31, 60};
            case D61_90 -> new int[] {61, 90};
            case D90_PLUS -> new int[] {91, Integer.MAX_VALUE};
            default -> throw new IllegalArgumentException("unknown bucket " + bucket);
        };
    }
}
