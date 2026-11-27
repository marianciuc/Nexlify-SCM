package com.marianciuc.nexifly.notification.routing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * "Notify these roles of this company" — one row of the matrix in note 12 §2 after it was applied to an event.
 *
 * @param companyId  company whose users receive it; {@link #ANY_COMPANY} = every company that has one of the roles
 *                   (public tender → all sellers)
 * @param roles      role codes; empty = every user of the company
 * @param type       AppNotification.type (ORDER, STOCK, LOGISTICS, PAYMENT, RFQ, ALERT)
 * @param category   preferences category (orders, invoices, rfq, risk, platform)
 * @param title      Polish title (fallback when there is no {@code textKey})
 * @param message    Polish message (fallback when there is no {@code textKey})
 * @param email      the matrix enables the e-mail channel for this event
 * @param textKey    key in {@link NotificationTemplates} (pl/en/ru); rendered per recipient locale; null = fixed text
 * @param params     placeholders of {@code textKey}
 * @param digest     null = e-mail right away; {@code HOURLY}/{@code DAILY} = collected into one digest e-mail
 * @param remindAt   extra e-mails of the same text at these instants (KYB re-verification: 7 and 1 day before)
 */
public record NotificationIntent(
        UUID companyId,
        Set<String> roles,
        String type,
        String category,
        String title,
        String message,
        String referenceId,
        String href,
        String source,
        String template,
        boolean email,
        String textKey,
        Map<String, String> params,
        String digest,
        List<Instant> remindAt) {

    /** Sentinel company: resolve the roles across all companies (no "whole company" fallback). */
    public static final UUID ANY_COMPANY = new UUID(0L, 0L);
    public static final String HOURLY = "HOURLY";
    public static final String DAILY = "DAILY";

    public NotificationIntent {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        params = params == null ? Map.of() : Map.copyOf(params);
        remindAt = remindAt == null ? List.of() : List.copyOf(remindAt);
    }

    /** Edition-1 shape: fixed Polish text, immediate e-mail. */
    public NotificationIntent(UUID companyId, Set<String> roles, String type, String category, String title,
                              String message, String referenceId, String href, String source, String template,
                              boolean email) {
        this(companyId, roles, type, category, title, message, referenceId, href, source, template, email, null,
                null, null, null);
    }
}
