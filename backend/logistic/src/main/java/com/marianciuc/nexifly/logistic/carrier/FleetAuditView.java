package com.marianciuc.nexifly.logistic.carrier;

import java.util.Map;

/**
 * One row of the change history (WS-6 §5.16). {@code at} is ISO with the Europe/Warsaw offset; {@code before} and
 * {@code after} hold the changed fields only ({@code before} is {@code null} for a creation).
 */
public record FleetAuditView(String id, String at, String actorEmail, String action, String entityType,
                             String entityId, String entityLabel, Map<String, Object> before,
                             Map<String, Object> after) {
}
