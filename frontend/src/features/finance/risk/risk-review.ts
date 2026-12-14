import type { RiskReview } from '@/api/finance';

const HOUR = 3600 * 1000;
/** Vault 82 SCR-605: SLA 4 h for the decision, automatic cancellation after 24 h. */
export const SLA_MS = 4 * HOUR;
export const AUTO_CANCEL_MS = 24 * HOUR;
/** SCR-606 S2: the auto-cancel banner replaces the SLA banner in the last 4 h before cancellation. */
export const AUTO_CANCEL_WARNING_MS = 4 * HOUR;

export interface ReviewTiming {
  /** Time left to the 4 h SLA (negative = overdue). */
  slaRemainingMs: number;
  waitingMs: number;
  autoCancelAt: Date;
  autoCancelRemainingMs: number;
  overdue: boolean;
  /** Which SCR-606 banner applies: base (time left), S1 (SLA exceeded), S2 (auto-cancel close). */
  banner: 'sla' | 'overdue' | 'autoCancel';
}

export function reviewTiming(review: Pick<RiskReview, 'heldAt'>, now = Date.now(), scenario?: string | null): ReviewTiming {
  const held = new Date(review.heldAt).getTime();
  const waitingMs = now - held;
  const slaRemainingMs = held + SLA_MS - now;
  const autoCancelAt = new Date(held + AUTO_CANCEL_MS);
  const autoCancelRemainingMs = autoCancelAt.getTime() - now;
  const overdue = slaRemainingMs < 0;
  let banner: ReviewTiming['banner'] = overdue ? 'overdue' : 'sla';
  if (autoCancelRemainingMs <= AUTO_CANCEL_WARNING_MS) banner = 'autoCancel';
  // Fixture demo of the Figma S-variants on any review (`?scenario=slaOverdue|autoCancel`).
  if (scenario === 'slaOverdue') banner = 'overdue';
  if (scenario === 'autoCancel') banner = 'autoCancel';
  return { slaRemainingMs, waitingMs, autoCancelAt, autoCancelRemainingMs, overdue, banner };
}

export const isReviewOpen = (r: Pick<RiskReview, 'status'>) => r.status === 'PENDING';
