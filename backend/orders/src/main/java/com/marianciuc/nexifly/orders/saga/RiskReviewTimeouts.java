package com.marianciuc.nexifly.orders.saga;

import com.marianciuc.nexifly.orders.domain.entity.OrderEn;

/**
 * What the saga timeout job needs from the manual risk review (step {@code RISK_REVIEW}): reject the order when the
 * review deadline passes. Implemented by {@code risk.RiskReviewService}; the interface keeps {@code saga} free of a
 * dependency on {@code risk} (no package cycle, T-ARCH-01).
 */
public interface RiskReviewTimeouts {

    void autoReject(OrderEn order);
}
