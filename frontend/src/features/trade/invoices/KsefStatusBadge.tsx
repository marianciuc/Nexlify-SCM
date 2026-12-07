import { useTranslation } from 'react-i18next';

import type { KsefStatus } from '@/api/billing/direct-invoices-types';
import { StatusChip } from '@/components/status/StatusChip';

import { KSEF_TONE, ksefProblemText } from './invoice-labels';

export interface KsefStatusBadgeProps {
  status: KsefStatus | string;
  /** Rejected invoices show the Polish reason under the badge; the code and the server's text go into its `title`. */
  errorCode?: string | null;
  errorText?: string | null;
  size?: 'sm' | 'md';
}

/** KSeF status of an invoice (pending, sent, accepted, rejected, not applicable) with the reason of a rejection. */
export function KsefStatusBadge({ status, errorCode, errorText, size }: KsefStatusBadgeProps) {
  const { t } = useTranslation();
  const known = status in KSEF_TONE;
  const rejected = status === 'REJECTED';
  return (
    <span className='inline-flex min-w-0 flex-col items-start gap-0.5' data-testid={`ksef-badge-${status}`}>
      <StatusChip
        tone={known ? KSEF_TONE[status as KsefStatus] : 'neutral'}
        label={t(`trade.invoices.ksef.${status}`, { defaultValue: status })}
        size={size}
      />
      {rejected ? (
        // the code and the server's text are for support: a tooltip, never the visible message
        <span
          className='type-caption text-destructive'
          data-testid='ksef-problem'
          role='note'
          title={[errorCode, errorText].filter(Boolean).join(' — ') || undefined}
        >
          {ksefProblemText(t, errorCode)}
        </span>
      ) : null}
    </span>
  );
}
