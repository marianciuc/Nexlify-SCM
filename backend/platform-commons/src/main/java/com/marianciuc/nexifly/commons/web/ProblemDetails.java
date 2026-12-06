package com.marianciuc.nexifly.commons.web;

import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Builds the Nexlify ProblemDetail shape: RFC 9457 fields + {@code code}, {@code errors[]}, {@code correlationId}. */
public final class ProblemDetails {

    public static final String CODE = "code";
    public static final String ERRORS = "errors";
    public static final String CORRELATION_ID = "correlationId";

    private ProblemDetails() {
    }

    public static ProblemDetail of(HttpStatusCode status, String code, String detail, List<FieldViolation> errors) {
        return of(status, code, detail, errors, Map.of());
    }

    public static ProblemDetail of(HttpStatusCode status, String code, String detail, List<FieldViolation> errors,
            Map<String, Object> properties) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setProperty(CODE, code);
        if (errors != null && !errors.isEmpty()) {
            pd.setProperty(ERRORS, errors);
        }
        if (properties != null) {
            properties.forEach(pd::setProperty);
        }
        return enrich(pd);
    }

    /** Adds {@code code} (from status when missing) and {@code correlationId} to an existing ProblemDetail. */
    public static ProblemDetail enrich(ProblemDetail pd) {
        if (pd.getProperties() == null || !pd.getProperties().containsKey(CODE)) {
            pd.setProperty(CODE, ErrorCodes.forStatus(pd.getStatus()));
        }
        String correlationId = MDC.get(CorrelationId.MDC_KEY);
        if (correlationId != null) {
            pd.setProperty(CORRELATION_ID, correlationId);
        }
        return pd;
    }
}
