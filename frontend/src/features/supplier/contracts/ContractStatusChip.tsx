import { CalendarClock, CircleCheck, CircleX } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { ContractStatus } from '@/api/catalog/seller-pricing-types';
import { StatusChip } from '@/components/status/StatusChip';
import { formatDate } from '@/lib/format';

/** Contract status (SCR-215/216): Aktywna · Od 01.12 (scheduled) · Zakończona. */
export function ContractStatusChip({ status, from, size }: { status: ContractStatus; from: string; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  if (status === 'ACTIVE') return <StatusChip size={size} tone='success' icon={CircleCheck} label={t('supplier.sales.contracts.status.ACTIVE')} />;
  if (status === 'SCHEDULED') return <StatusChip size={size} tone='info' icon={CalendarClock} label={t('supplier.sales.contracts.status.SCHEDULED', { date: formatDate(from).slice(0, 5) })} />;
  return <StatusChip size={size} tone='muted' icon={CircleX} label={t('supplier.sales.contracts.status.ENDED')} />;
}
