import { Link } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { OrderDocRef, PriceSource } from '@/api/trade';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip';
import { formatMoney } from '@/lib/format';

import { documentTarget } from '../../warehouse/documents/doc-meta';

type DocTarget = Parameters<typeof documentTarget>[0];

const TONE: Record<string, StatusTone> = {
  DRAFT: 'neutral',
  CONFIRMED: 'info',
  SENT: 'info',
  PARTIALLY_ISSUED: 'progress',
  PARTIALLY_RECEIVED: 'progress',
  ISSUED: 'success',
  RECEIVED: 'success',
  CLOSED: 'muted',
  CANCELLED: 'danger',
};

/** Status of a sales or purchase order. */
export function OrderStatusChip({ status, size }: { status: string; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  return <StatusChip tone={TONE[status] ?? 'neutral'} label={t(`trade.orderStatus.${status}`)} size={size} />;
}

const SOURCE_TONE: Record<PriceSource, StatusTone> = {
  INDIVIDUAL: 'success',
  PRICE_LIST: 'info',
  BASE: 'neutral',
  MANUAL: 'warning',
};

/** Where a line price came from (INDIVIDUAL, PRICE_LIST, BASE, MANUAL). */
export function PriceSourceBadge({ source }: { source: PriceSource | string | null | undefined }) {
  const { t } = useTranslation();
  if (!source) return null;
  return <StatusChip tone={SOURCE_TONE[source as PriceSource] ?? 'neutral'} label={t(`trade.priceSource.${source}`)} />;
}

/** A sum in PLN; nothing for a key the server did not send (never "—" or 0 for an absent amount). */
export function orderMoney(value: number | string | null | undefined): string | null {
  return value === null || value === undefined ? null : formatMoney(value);
}

/** The stock documents (WZ / PZ) of an order, each a link to its screen (drafts continue in their form). */
export function OrderDocuments({ documents }: { documents: OrderDocRef[] }) {
  const { t } = useTranslation();
  if (documents.length === 0) return <p className='type-body text-muted-foreground'>{t('trade.orders.noDocuments')}</p>;
  return (
    <ul className='flex flex-col gap-2'>
      {documents.map(doc => (
        <li key={doc.id} className='flex flex-wrap items-center gap-x-3 gap-y-1'>
          <Link {...documentTarget(doc as DocTarget)} className='type-mono text-primary hover:underline'>
            {doc.number ?? t('trade.orders.draftDocument', { type: doc.type })}
          </Link>
          <StatusChip
            tone={doc.status === 'POSTED' ? 'success' : doc.status === 'CANCELLED' ? 'danger' : 'neutral'}
            label={t(`trade.orders.docStatus.${doc.status}`, { defaultValue: doc.status })}
          />
        </li>
      ))}
    </ul>
  );
}

/** A button that is disabled for a reason: the tooltip says why (a disabled button gets no hover of its own). */
export function WithReason({
  reason,
  children,
  testId = 'disabled-reason',
}: {
  reason: string | null;
  children: React.ReactNode;
  testId?: string;
}) {
  if (!reason) return <>{children}</>;
  return (
    <Tooltip>
      <TooltipTrigger asChild>
        <span tabIndex={0} className='inline-flex' data-testid={testId}>
          {children}
        </span>
      </TooltipTrigger>
      <TooltipContent>{reason}</TooltipContent>
    </Tooltip>
  );
}

/** ISO date (2000-2100) check shared by both order forms. */
export const DATE_MIN = '2000-01-01';
export const DATE_MAX = '2100-12-31';
export const dateInRange = (value: string) => !value || (value >= DATE_MIN && value <= DATE_MAX);
