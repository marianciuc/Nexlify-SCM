package com.marianciuc.nexifly.billing.settlement;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends to {@code finance_audit} in the caller's transaction (spec §5.14): the actor comes from the request when
 * there is one, otherwise it is {@code "system"} (jobs, events). Amounts in {@code details} are written as strings.
 */
@Component
@RequiredArgsConstructor
public class FinanceAuditLog {

    // Actions (§5.14).
    public static final String REGISTER_CREATED = "REGISTER_CREATED";
    public static final String REGISTER_UPDATED = "REGISTER_UPDATED";
    public static final String REGISTER_ARCHIVED = "REGISTER_ARCHIVED";
    public static final String PAYMENT_POSTED = "PAYMENT_POSTED";
    public static final String PAYMENT_CANCELLED = "PAYMENT_CANCELLED";
    public static final String PAYMENT_STORNO = "PAYMENT_STORNO";
    public static final String WARNINGS_ACKNOWLEDGED = "WARNINGS_ACKNOWLEDGED";
    public static final String ALLOCATION_CREATED = "ALLOCATION_CREATED";
    public static final String ALLOCATION_RELEASED = "ALLOCATION_RELEASED";
    public static final String REPORT_CLOSED = "REPORT_CLOSED";
    public static final String REPORT_REOPENED = "REPORT_REOPENED";
    public static final String PURCHASE_INVOICE_REGISTERED = "PURCHASE_INVOICE_REGISTERED";
    public static final String PURCHASE_INVOICE_UPDATED = "PURCHASE_INVOICE_UPDATED";
    public static final String PURCHASE_INVOICE_CANCELLED = "PURCHASE_INVOICE_CANCELLED";
    public static final String DUNNING_LETTER_GENERATED = "DUNNING_LETTER_GENERATED";

    // Entity types.
    public static final String CASH_REGISTER = "CASH_REGISTER";
    public static final String PAYMENT = "PAYMENT";
    public static final String ALLOCATION = "ALLOCATION";
    public static final String CASH_REPORT = "CASH_REPORT";
    public static final String PURCHASE_INVOICE = "PURCHASE_INVOICE";
    public static final String COUNTERPARTY = "COUNTERPARTY";

    public static final String SYSTEM = "system";
    /** Longest JSON {@code details} a record may carry; a larger payload is rejected (not truncated: cut JSON is invalid). */
    public static final int DETAILS_MAX = 8000;

    private final FinanceAuditRepository entries;
    private final JsonMapper json;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID companyId, String action, String entityType, UUID entityId, String entityNumber,
                       Map<String, Object> details) {
        FinanceAuditEntry e = new FinanceAuditEntry();
        e.setId(UUID.randomUUID());
        e.setCompanyId(companyId);
        e.setAt(clock.instant());
        TenantContext.current().ifPresentOrElse(user -> {
            e.setActorId(user.userId());
            e.setActorEmail(actorEmail(user));
        }, () -> e.setActorEmail(SYSTEM));
        e.setAction(action);
        e.setEntityType(entityType);
        e.setEntityId(entityId);
        e.setEntityNumber(entityNumber);
        String text = json.writeValueAsString(normalised(details));
        if (text.length() > DETAILS_MAX) {
            throw new IllegalArgumentException("finance audit details exceed " + DETAILS_MAX + " characters");
        }
        e.setDetails(text);
        entries.save(e);
    }

    private static String actorEmail(CurrentUser user) {
        return user.email() != null && !user.email().isBlank() ? user.email() : String.valueOf(user.userId());
    }

    /** BigDecimal values become {@code "1230.00"} strings; a null map is an empty object. */
    private static Map<String, Object> normalised(Map<String, Object> details) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (details != null) {
            details.forEach((k, v) -> out.put(k, v instanceof BigDecimal d ? Amounts.str(d) : v));
        }
        return out;
    }
}
