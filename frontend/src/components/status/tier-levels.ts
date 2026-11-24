import type {TierLevel} from './TierBadge';

// ------------------------------------------------------------------------------- thresholds (81 §3.1)

/** Buyer credit score → tier letter: A ≤ 25, B ≤ 50, C ≤ 75, D > 75. */
export function buyerTier(score: number): 'A' | 'B' | 'C' | 'D' {
    if (score <= 25) return 'A';
    if (score <= 50) return 'B';
    if (score <= 75) return 'C';
    return 'D';
}

/** Buyer tier → badge level (A/B good, C mid, D bad). Use `label={t('tier.buyer.' + tier)}` for the letter. */
export const buyerTierLevel = (tier: 'A' | 'B' | 'C' | 'D'): TierLevel =>
    tier === 'D' ? 'Bad' : tier === 'C' ? 'Mid' : 'Good';

/** KYB risk score: LOW < 20, MEDIUM 20–59, HIGH ≥ 60. */
export const kybLevel = (score: number): TierLevel => (score >= 60 ? 'Bad' : score >= 20 ? 'Mid' : 'Good');

/** Delivery slack in minutes: ≥ 90 on time, 30–89 possible delay, < 30 at risk. */
export const deliveryLevel = (slackMinutes: number): TierLevel =>
    slackMinutes >= 90 ? 'Good' : slackMinutes >= 30 ? 'Mid' : 'Bad';

/** Seller reliability S_s: ≥ 60 good, 40–59 low, < 40 excluded. */
export const sellerLevel = (score: number): TierLevel => (score >= 60 ? 'Good' : score >= 40 ? 'Mid' : 'Bad');

/** Margin in percent points: ≥ 10 good, 5–10 low, < 5 below minimum (blocks saving). */
export const marginLevel = (percent: number): TierLevel => (percent >= 10 ? 'Good' : percent >= 5 ? 'Mid' : 'Bad');
