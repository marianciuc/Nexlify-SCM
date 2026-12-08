package com.marianciuc.nexifly.analytics.forecast.service;

import java.time.Instant;
import java.util.List;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;

/** Error codes of the forecast (spec §7.4); one HTTP status per code. */
public final class ForecastErrors {

    /** 409: a manual or settings run less than 10 minutes after the previous one; property {@code nextAllowedAt}. */
    public static final String FORECAST_RUN_TOO_SOON = "FORECAST_RUN_TOO_SOON";
    /** 422: a forecast setting outside its range (spec §5.12); {@code errors} name the fields. */
    public static final String FORECAST_SETTINGS_INVALID = "FORECAST_SETTINGS_INVALID";

    private ForecastErrors() {
    }

    public static DomainException runTooSoon(Instant nextAllowedAt) {
        return new ConflictException(FORECAST_RUN_TOO_SOON,
                "The forecast was recalculated less than 10 minutes ago; next run allowed at " + nextAllowedAt)
                .withProperty("nextAllowedAt", nextAllowedAt.toString());
    }

    /** A PRODUCT run of the same product inside {@link ForecastRunService#PRODUCT_LIMIT}. */
    public static DomainException productRunTooSoon(Instant nextAllowedAt) {
        return new ConflictException(FORECAST_RUN_TOO_SOON,
                "This product was recalculated less than a minute ago; next run allowed at " + nextAllowedAt)
                .withProperty("nextAllowedAt", nextAllowedAt.toString());
    }

    public static DomainException settingsInvalid(List<FieldViolation> errors) {
        return new ValidationException(FORECAST_SETTINGS_INVALID, "Forecast settings are out of range", errors);
    }

    static FieldViolation violation(String field, String message) {
        return new FieldViolation(field, FORECAST_SETTINGS_INVALID, message);
    }
}
