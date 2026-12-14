package com.marianciuc.nexifly.analytics.forecast.domain;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Lead time from "order sent → first live PZ" with the source order of spec §5.8. */
public final class LeadTimeEstimator {

    public static final int MIN_OBSERVATIONS = 3;
    public static final int LAST = 10;
    public static final int WINDOW_DAYS = 365;

    private LeadTimeEstimator() {
    }

    /**
     * Per purchase order: the first non-reversed PZ (Warsaw date) minus the sent date (else the order date); only PZ
     * of the last 365 days, negative values dropped. Sorted by receipt date, then purchase order number.
     */
    public static List<LeadTime.Observation> observations(List<ReceiptLine> lines, LocalDate today) {
        LocalDate from = today.minusDays(WINDOW_DAYS);
        Map<UUID, ReceiptLine> first = new LinkedHashMap<>();
        for (ReceiptLine line : lines) {
            if (line.reversed() || line.postedAt() == null) {
                continue;
            }
            ReceiptLine current = first.get(line.purchaseOrderId());
            if (current == null || line.postedAt().isBefore(current.postedAt())) {
                first.put(line.purchaseOrderId(), line);
            }
        }
        List<LeadTime.Observation> result = new ArrayList<>();
        for (ReceiptLine line : first.values()) {
            LocalDate receipt = warsaw(line.postedAt());
            if (receipt.isBefore(from)) {
                continue;
            }
            LocalDate sent = line.sentAt() != null ? warsaw(line.sentAt()) : line.orderDate();
            if (sent == null) {
                continue;
            }
            long days = ChronoUnit.DAYS.between(sent, receipt);
            if (days < 0) {
                continue;
            }
            result.add(new LeadTime.Observation(line.purchaseOrderNumber(), line.supplierName(), sent, receipt,
                    line.documentNumber(), (int) days));
        }
        result.sort(Comparator.comparing(LeadTime.Observation::firstReceiptOn)
                .thenComparing(LeadTime.Observation::purchaseOrderNumber,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
        return List.copyOf(result);
    }

    /** OVERRIDE → pair ≥ 3 (last 10) → supplier ≥ 3 (last 10) → DEFAULT. */
    public static LeadTime estimate(Integer overrideDays, List<LeadTime.Observation> pair,
            List<LeadTime.Observation> supplierAll, int defaultDays) {
        if (overrideDays != null) {
            return new LeadTime(overrideDays, 0, LeadTimeSource.OVERRIDE, null, null, List.of());
        }
        if (pair.size() >= MIN_OBSERVATIONS) {
            return observed(pair, LeadTimeSource.OBSERVED_PRODUCT);
        }
        if (supplierAll.size() >= MIN_OBSERVATIONS) {
            return observed(supplierAll, LeadTimeSource.OBSERVED_SUPPLIER);
        }
        return new LeadTime(defaultDays, 0, LeadTimeSource.DEFAULT, null, null, List.of());
    }

    private static LeadTime observed(List<LeadTime.Observation> all, LeadTimeSource source) {
        List<LeadTime.Observation> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparing(LeadTime.Observation::firstReceiptOn));
        List<LeadTime.Observation> used = sorted.subList(Math.max(0, sorted.size() - LAST), sorted.size());
        double mean = used.stream().mapToInt(LeadTime.Observation::days).average().orElse(0);
        double ss = 0;
        for (LeadTime.Observation o : used) {
            ss += (o.days() - mean) * (o.days() - mean);
        }
        double sd = Math.sqrt(ss / (used.size() - 1));
        String supplier = used.get(used.size() - 1).supplierName();
        return new LeadTime(mean, sd, source, null, supplier, used);
    }

    private static LocalDate warsaw(Instant instant) {
        return instant.atZone(NexlifyTime.ZONE).toLocalDate();
    }
}
