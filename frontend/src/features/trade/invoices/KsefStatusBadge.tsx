import { useTranslation } from 'react-i18next';

import type { KsefStatus } from '@/api/billing/direct-invoices-types';
import { StatusChip } from '@/components/status/StatusChip';

import { KSEF_TONE, ksefProblemText } from './invoice-labels';

export interface KsefStatusBadgeProps {
  status: KsefStatus | string;
  /** Rejected invoices show the code and its Polish text under the badge. */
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
      {rejected && (errorCode || errorText) ? (
        <span className='type-caption text-destructive' data-testid='ksef-problem' role='note'>
          {errorCode ? <span className='type-mono'>{errorCode}</span> : null}
          {errorCode ? ' — ' : null}
          {ksefProblemText(t, errorCode, errorText)}
        </span>
      ) : null}
    </span>
  );
}
