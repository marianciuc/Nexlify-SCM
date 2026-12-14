package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Lead time in days with its sample standard deviation (0 for OVERRIDE, DEFAULT and fewer than 3 observations). */
public record LeadTime(double days, double sdDays, LeadTimeSource source, UUID supplierId, String supplierName,
        List<Observation> observations) {

    public LeadTime {
        observations = List.copyOf(observations);
    }

    /** The supplier is known to the caller (the estimator only sees names). */
    public LeadTime withSupplier(UUID id, String name) {
        return new LeadTime(days, sdDays, source, id, name, observations);
    }

    /** One purchase order: sent (or ordered) on, first live PZ on, in days. */
    public record Observation(String purchaseOrderNumber, String supplierName, LocalDate sentOn,
            LocalDate firstReceiptOn, String documentNumber, int days) {
    }
}
