package com.marianciuc.nexifly.orders.domain;

/** Saga steps of the order orchestrator (vault note 08 §5.1). */
public enum SagaStep {
    /** DRAFT order held by RiskPolicy, waits for a finance decision (auto-cancel after 24 h). */
    RISK_REVIEW,
    RESERVING,
    INVOICING,
    AWAITING_PAYMENT,
    FULFILLING,
    IN_DELIVERY,
    CLOSING,
    /** Order disputed: the saga waits for the moderator, no timeout. */
    DISPUTED,
    COMPENSATING,
    DONE
}
