package com.marianciuc.nexifly.users.domain;

/** KYB risk tier: LOW &lt; 20, MEDIUM 20–59, HIGH ≥ 60 points (vault 37 §5). */
public enum RiskTier {
    LOW, MEDIUM, HIGH;

    public static RiskTier fromPoints(int points) {
        if (points >= 60) {
            return HIGH;
        }
        return points >= 20 ? MEDIUM : LOW;
    }
}
