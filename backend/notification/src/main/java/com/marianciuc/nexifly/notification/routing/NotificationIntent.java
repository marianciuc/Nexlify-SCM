package com.marianciuc.nexifly.notification.routing;

import java.util.Set;
import java.util.UUID;

/**
 * "Notify these roles of this company" — one row of the matrix in note 12 §2 after it was applied to an event.
 *
 * @param companyId  company whose users receive it
 * @param roles      role codes; empty = every user of the company
 * @param type       AppNotification.type (ORDER, STOCK, LOGISTICS, PAYMENT, RFQ, ALERT)
 * @param category   preferences category (orders, invoices, rfq, risk, platform)
 * @param email      the matrix enables the e-mail channel for this event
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
        boolean email) {

    public NotificationIntent {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }
}
