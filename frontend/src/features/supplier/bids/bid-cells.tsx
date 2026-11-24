import { Clock, PackageCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { SellerBid } from '@/api/rfq';
import { StatusChip } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatDate } from '@/lib/format';

const HOUR = 3_600_000;

/** Ticks once a minute (remaining-time chips). */
export function useNow(intervalMs = 60_000): number {
  const [now, setNow] = React.useState(() => Date.now());
  React.useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), intervalMs);
    return () => window.clearInterval(id);
  }, [intervalMs]);
  return now;
}

/** Compact remaining time "2 d 2 h" / "10 d" / "5 h 12 min" (SCR-217 "Pozostało"). Warning below 3 days. */
export function RemainingChip({ deadline }: { deadline: string }) {
  const { t } = useTranslation();
  const now = useNow();
  const ms = new Date(deadline).getTime() - now;
  if (ms <= 0) return <StatusChip tone='muted' icon={Clock} label={t('supplier.sales.rfq.closed')} />;
  const days = Math.floor(ms / (24 * HOUR));
  const hours = Math.floor((ms % (24 * HOUR)) / HOUR);
  const minutes = Math.floor((ms % HOUR) / 60_000);
  const label =
    days >= 3
      ? t('supplier.sales.common.remainDays', { d: days })
      : days >= 1
        ? t('supplier.sales.common.remainDaysHours', { d: days, h: hours })
        : t('supplier.sales.common.remainHours', { h: hours, m: minutes });
  return <StatusChip tone={days < 3 ? 'warning' : 'neutral'} icon={Clock} label={label} />;
}

/** SCR-220 "Wynik / termin": counter timer, deadline, order from the award or an empty marker. */
export function BidResultChip({ bid, deadline, counterDue }: { bid: SellerBid; deadline: string | undefined; counterDue: string | undefined }) {
  const { t } = useTranslation();
  const now = useNow();
  if (bid.status === 'COUNTERED' && counterDue) {
    const hours = Math.max(0, Math.floor((new Date(counterDue).getTime() - now) / HOUR));
    return <StatusChip tone='warning' icon={Clock} label={t('supplier.sales.myBids.table.hoursLeft', { hours })} />;
  }
  if (bid.orderNumber) return <StatusChip tone='success' icon={PackageCheck} label={bid.orderNumber} className='font-mono' />;
  if ((bid.status === 'SUBMITTED' || bid.status === 'DRAFT' || bid.status === 'SHORTLISTED') && deadline) {
    return <StatusChip tone='neutral' icon={Clock} label={t('supplier.sales.myBids.table.deadline', { date: formatDate(deadline).slice(0, 5) })} />;
  }
  return <StatusChip tone='muted' label={EMPTY_VALUE} />;
}

/** Bid status (81 `bid` machine); a seller-side draft is shown as "Szkic". */
export function BidStatusChip({ status, size }: { status: SellerBid['status']; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  if (status === 'DRAFT') return <StatusChip tone='neutral' label={t('status.offer.DRAFT')} size={size} />;
  return <StatusChip machine='bid' status={status} size={size} />;
}
