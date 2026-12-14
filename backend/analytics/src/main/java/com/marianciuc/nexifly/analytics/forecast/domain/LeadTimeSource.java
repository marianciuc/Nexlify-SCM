package com.marianciuc.nexifly.analytics.forecast.domain;

/** Where a lead time comes from, in order of precedence (spec §5.8). */
public enum LeadTimeSource {
    OVERRIDE, OBSERVED_PRODUCT, OBSERVED_SUPPLIER, DEFAULT
}
