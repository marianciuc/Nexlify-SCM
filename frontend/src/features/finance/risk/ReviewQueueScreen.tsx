import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight, Banknote, CircleCheck, Clock, Hourglass, Inbox } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useRiskQueueStatsQuery, useRiskReviewsQuery, type RiskReview } from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { StatusChip } from '@/components/status/StatusChip';
import { useMinuteTick } from '@/features/platform/common/sla';
import { formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

import { BuyerTierBadge, useDuration } from '../common';

import { isReviewOpen, reviewTiming } from './risk-review';

const column = createColumnHelper<RiskReview>();

export const rulesText = (r: RiskReview) => r.rules.map((rule) => `${rule.code} ${rule.label}`).join(' · ');

/** SCR-605 Kolejka weryfikacji ryzyka (Figma 95:3461): orders held by R1–R8, SLA 4 h; E "Brak zamówień do weryfikacji". */
export function ReviewQueueScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useRiskReviewsQuery();
  const stats = useRiskQueueStatsQuery();
  const now = useMinuteTick();
  const duration = useDuration();

  const pending = React.useMemo(() => (query.data ?? []).filter(isReviewOpen), [query.data]);
  const overdue = pending.filter((r) => reviewTiming(r, now).overdue).length;
  const held = pending.reduce((sum, r) => sum + Math.round(Number(r.amountGross) * 100), 0) / 100;
  const empty = query.isSuccess && pending.length === 0;

  const open = React.useCallback(
    (r: RiskReview) => void navigate({ to: '/admin/risk/reviews/$reviewId', params: { reviewId: r.id } }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<RiskReview>[]>(
    () => [
      column.accessor('orderNumber', {
        header: t('finance.risk.queue.columns.order'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '166px', mobile: 'title', label: t('finance.risk.queue.columns.order') },
      }),
      column.accessor((r) => r.buyer.name, {
        id: 'buyer',
        header: t('finance.risk.queue.columns.buyer'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '166px', mobile: 'subtitle', label: t('finance.risk.queue.columns.buyer') },
      }),
      column.accessor((r) => r.buyer.tier, {
        id: 'tier',
        header: t('finance.risk.queue.columns.tier'),
        cell: (info) => (
          <StatusCell>
            <BuyerTierBadge tier={info.getValue()} />
          </StatusCell>
        ),
        enableSorting: false,
        meta: { type: 'status', width: '108px', label: t('finance.risk.queue.columns.tier') },
      }),
      column.display({
        id: 'rules',
        header: t('finance.risk.queue.columns.rules'),
        cell: (info) => <TextCell className='max-w-60' title={rulesText(info.row.original)}>{rulesText(info.row.original)}</TextCell>,
        enableSorting: false,
        meta: { width: '240px', label: t('finance.risk.queue.columns.rules') },
      }),
      column.accessor('amountGross', {
        header: t('finance.risk.queue.columns.amount'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '127px', label: t('finance.risk.queue.columns.amount') },
      }),
      column.display({
        id: 'sla',
        header: t('finance.risk.queue.columns.sla'),
        cell: (info) => {
          const timing = reviewTiming(info.row.original, now);
          return (
            <TextCell className={timing.overdue ? 'text-status-danger-fg' : undefined}>
              {timing.overdue ? `−${duration(timing.slaRemainingMs)}` : duration(timing.slaRemainingMs)}
            </TextCell>
          );
        },
        enableSorting: false,
        meta: { width: '127px', label: t('finance.risk.queue.columns.sla') },
      }),
      column.display({
        id: 'status',
        header: t('finance.risk.queue.columns.status'),
        cell: (info) =>
          reviewTiming(info.row.original, now).overdue ? (
            <StatusChip tone='danger' icon={Clock} label={t('finance.risk.queue.statusLabel.OVERDUE')} />
          ) : (
            <StatusChip tone='warning' icon={Hourglass} label={t('finance.risk.queue.statusLabel.PENDING')} />
          ),
        enableSorting: false,
        meta: { type: 'status', width: '166px', mobile: 'trailing', label: t('finance.risk.queue.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('finance.risk.queue.open'), icon: ArrowUpRight, onSelect: () => open(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [duration, now, open, t]
  );

  const s = stats.data;
  return (
    <ListPage
      header={{ title: t('finance.risk.queue.title'), subtitle: t('finance.risk.queue.subtitle') }}
      above={
        empty ? null : (
          <KpiGrid label={t('finance.risk.queue.kpi.label')}>
            <KpiCard
              label={t('finance.risk.queue.kpi.inQueue')}
              icon={Inbox}
              loading={query.isLoading}
              value={query.data ? formatNumber(pending.length) : null}
              comparison={query.data ? t('finance.risk.queue.kpi.overdue', { count: overdue }) : null}
            />
            <KpiCard
              label={t('finance.risk.queue.kpi.median')}
              icon={Clock}
              loading={stats.isLoading}
              error={stats.isError}
              onRetry={() => void stats.refetch()}
              value={s ? duration(s.medianDecisionMinutes * 60000) : null}
              delta={
                s
                  ? { value: `${s.medianDeltaMinutes < 0 ? '−' : '+'}${formatNumber(Math.abs(s.medianDeltaMinutes))} min`, direction: s.medianDeltaMinutes < 0 ? 'down' : 'up', positive: s.medianDeltaMinutes < 0 }
                  : undefined
              }
              comparison={t('finance.risk.queue.kpi.days7')}
            />
            <KpiCard
              label={t('finance.risk.queue.kpi.approved')}
              icon={CircleCheck}
              loading={stats.isLoading}
              error={stats.isError}
              onRetry={() => void stats.refetch()}
              value={s ? `${formatNumber(Math.round((s.approved7d / Math.max(1, s.decided7d)) * 100))}\u00a0%` : null}
              comparison={s ? t('finance.risk.queue.kpi.approvedOf', { approved: s.approved7d, total: s.decided7d }) : null}
            />
            <KpiCard
              label={t('finance.risk.queue.kpi.held')}
              icon={Banknote}
              loading={query.isLoading}
              value={query.data ? formatMoney(held.toFixed(2)) : null}
              comparison={query.data ? t('finance.risk.queue.kpi.heldOrders', { count: pending.length }) : null}
            />
          </KpiGrid>
        )
      }
      table={{
        label: t('finance.risk.queue.tableLabel'),
        columns,
        data: pending,
        getRowId: (r) => r.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('finance.common.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: <EmptyState size='page' title={t('finance.risk.queue.empty.title')} />,
      }}
    />
  );
}
