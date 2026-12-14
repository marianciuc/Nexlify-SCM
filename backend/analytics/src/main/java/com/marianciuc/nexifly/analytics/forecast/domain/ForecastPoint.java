package com.marianciuc.nexifly.analytics.forecast.domain;

import java.time.LocalDate;

/** One future week: forecast and its 80 % interval, quantities rounded to 2 decimals. */
public record ForecastPoint(LocalDate week, double value, double lo80, double hi80) {
}
