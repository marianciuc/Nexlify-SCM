package com.marianciuc.nexifly.analytics.forecast.service;

/** What started a forecast run (column {@code forecast_runs.trigger}). */
public enum RunTrigger {
    NIGHTLY, MANUAL, SETTINGS, PRODUCT;

    /** MANUAL and SETTINGS runs share the 10-minute limit (plan decision 8). */
    public boolean limited() {
        return this == MANUAL || this == SETTINGS;
    }
}
