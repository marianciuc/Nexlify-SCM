import { useTranslation } from 'react-i18next';

import type { MixupHint, MixupStatus } from '@/api/warehouse/mixups';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDateTime, formatMoney, formatNumber } from '@/lib/format';

import { useUserLabel } from '../shared/user-label';

/** Similarity of the two products, 0..1, as a percentage. */
export const scorePercent = (score: number) => `${Math.round(score * 100)} %`;

const TONE: Record<MixupStatus, 'warning' | 'success' | 'neutral'> = {
  NEW: 'warning',
  ACCEPTED: 'success',
  DISMISSED: 'neutral',
};

export function MixupStatusChip({ status }: { status: MixupStatus }) {
  const { t } = useTranslation();
  return <StatusChip tone={TONE[status]} label={t(`warehouse.mixups.status.${status}`)} />;
}

/** "Przyjęto przez Anna Nowak, 6 gru 2026 17:58" — who decided and when (the audit the owner asked for). */
export function useDecisionText(): (hint: MixupHint) => string | null {
  const { t } = useTranslation();
  const userLabel = useUserLabel();
  return hint =>
    hint.status === 'NEW' || (!hint.decidedBy && !hint.decidedAt)
      ? null
      : t(`warehouse.mixups.decision.${hint.status}`, {
          user: userLabel(hint.decidedBy),
          at: hint.decidedAt ? formatDateTime(hint.decidedAt) : '—',
        });
}

/** `valueDiff` in zł with a sign; "—" when the server sent none. */
export function valueDiffText(hint: Pick<MixupHint, 'valueDiff'>): string {
  if (hint.valueDiff == null) return '—';
  const value = Number(hint.valueDiff);
  if (Number.isNaN(value)) return hint.valueDiff;
  return `${value > 0 ? '+' : value < 0 ? '−' : ''}${formatMoney(Math.abs(value).toFixed(2))}`;
}

export const qtyText = (qty: number) => formatNumber(qty);
