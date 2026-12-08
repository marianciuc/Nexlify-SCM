package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;

/** One rolling-origin step: the week, its actual demand and the forecast made from the weeks before it. */
public record BacktestPoint(LocalDate week, double actual, double forecast) {
}
