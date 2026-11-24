import { CircleCheck, Clock, type LucideIcon, RefreshCw, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatNumber, formatTime, type DateInput } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `WebhookDeliveryRow` (22:3437) `State`. */
export type WebhookDeliveryState = 'Success' | 'Retrying' | 'Failed';

const CHIP: Record<WebhookDeliveryState, { tone: StatusTone; icon: LucideIcon }> = {
  Success: { tone: 'success', icon: CircleCheck },
  Retrying: { tone: 'warning', icon: Clock },
  Failed: { tone: 'danger', icon: TriangleAlert },
};

export interface WebhookDeliveryRowProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  state: WebhookDeliveryState;
  /** Last HTTP status (`200`, `503`); `null` = no response (timeout). */
  httpStatus: number | null;
  /** Event type (`order.status_changed`). */
  event: string;
  url: string;
  /** Attempt number (Retrying: `2` of `maxAttempts`; Failed: total attempts). */
  attempt?: number;
  maxAttempts?: number;
  /** Success: response time. */
  durationMs?: number;
  /** Retrying: next attempt (exponential backoff). */
  nextAttemptAt?: DateInput;
  deliveredAt: DateInput;
  onRetry?: () => void;
  onDetails?: () => void;
  retrying?: boolean;
}

/** Webhook delivery (SCR-811): response code, event, URL, timing, attempts with backoff, manual resend. */
export function WebhookDeliveryRow({
  state,
  httpStatus,
  event,
  url,
  attempt = 1,
  maxAttempts = 5,
  durationMs,
  nextAttemptAt,
  deliveredAt,
  onRetry,
  onDetails,
  retrying,
  className,
  ...props
}: WebhookDeliveryRowProps) {
  const { t } = useTranslation();
  const chip = CHIP[state];
  const code = httpStatus === null ? t('domain.webhook.timeout') : String(httpStatus);
  const chipLabel =
    state === 'Success'
      ? t('domain.webhook.ok', { code })
      : state === 'Retrying'
        ? t('domain.webhook.retrying', { attempt, max: maxAttempts })
        : t('domain.webhook.abandoned', { code });
  const timing =
    state === 'Success'
      ? durationMs !== undefined
        ? `${formatNumber(durationMs)} ms`
        : null
      : state === 'Retrying'
        ? nextAttemptAt
          ? t('domain.webhook.next', { time: formatTime(nextAttemptAt) })
          : null
        : t('domain.webhook.attempts', { count: attempt });

  return (
    <div
      data-slot='webhook-delivery-row'
      data-state={state}
      className={cn('flex flex-wrap items-center gap-x-4 gap-y-1 border-b border-border bg-card px-4 py-2.5 md:flex-nowrap', className)}
      {...props}
    >
      <StatusChip tone={chip.tone} icon={chip.icon} label={chipLabel} />
      <span className='w-[200px] shrink-0 truncate type-mono text-foreground'>{event}</span>
      <span className='min-w-0 flex-1 basis-40 truncate type-mono text-muted-foreground' title={url}>
        {url}
      </span>
      {timing ? <span className='type-caption text-muted-foreground whitespace-nowrap'>{timing}</span> : null}
      <span className='type-caption text-muted-foreground whitespace-nowrap tabular-nums'>{formatDateTime(deliveredAt)}</span>
      {state === 'Success' ? (
        onDetails ? (
          <Button type='button' variant='ghost' size='sm' className='type-body-strong' onClick={onDetails}>
            {t('domain.webhook.details')}
          </Button>
        ) : null
      ) : onRetry ? (
        <Button type='button' variant='ghost' size='sm' className='type-body-strong' onClick={onRetry} disabled={retrying}>
          <RefreshCw aria-hidden='true' className={cn(retrying && 'motion-safe:animate-spin')} />
          {t('domain.webhook.resend')}
        </Button>
      ) : null}
    </div>
  );
}

WebhookDeliveryRow.displayName = 'WebhookDeliveryRow';
