package com.marianciuc.nexifly.analytics.forecast.domain;

/** Product status of spec §5.9; declaration order is the sort order of the screen. */
public enum ReplenishmentStatus {
    ORDER_NOW, ORDER_SOON, OVERSTOCK, DEAD, OK, NO_HISTORY, EXCLUDED
}
