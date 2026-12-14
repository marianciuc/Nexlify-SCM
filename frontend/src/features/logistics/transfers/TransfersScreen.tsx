import { createColumnHelper } from '@tanstack/react-table';
import {
  Banknote,
  Boxes,
  ChevronDown,
  ChevronUp,
  CircleAlert,
  Inbox,
  Info,
  Route as RouteIcon,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isScenario } from '@/api/fixture-scenario';
import { OPS_TODAY, usePoolTransfersQuery, type PoolTransfer } from '@/api/logistics';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
} from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { BackLink } from '@/components/navigation/BackLink';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import {
  EMPTY_VALUE,
  formatMoney,
  formatNumber,
  formatQuantity,
  formatTime,
  intlLocale,
} from '@/lib/format';
import { ListPage } from '@/patterns';

import { useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';

const col = createColumnHelper<PoolTransfer>();

/**
 * SCR-414 Przesunięcia w puli (/logistics/transfers): inter-warehouse transfers inserted into return legs, price,
 * status (82; flow 45). A row expands (84 SCR-414.01). X: TRANSFER_NOT_INSERTABLE (`?scenario=notInsertable` shows
 * the page banner; the row explains the error inline).
 */
export function TransfersScreen() {
  const { t, i18n } = useTranslation();
  const lp = useLogisticsPath();
  const fmt = useLogisticsFormat();
  const query = usePoolTransfersQuery();
  const [expanded, setExpanded] = React.useState<Set<string>>(() => new Set());
  const data = query.data;
  const transfers = React.useMemo(() => data?.transfers ?? [], [data]);

  const toggle = React.useCallback(
    (id: string) =>
      setExpanded(prev => {
        const next = new Set(prev);
        if (next.has(id)) next.delete(id);
        else next.add(id);
        return next;
      }),
    []
  );

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        header: t('logistics.transfers.col.transfer'),
        meta: { type: 'mono', width: '170px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.display({
        id: 'route',
        header: t('logistics.transfers.col.route'),
        meta: { label: t('logistics.transfers.col.route'), width: '130px', mobile: 'subtitle' },
        cell: c => <TextCell>{`${c.row.original.from} → ${c.row.original.to}`}</TextCell>,
      }),
      col.display({
        id: 'load',
        header: t('logistics.transfers.col.load'),
        meta: { label: t('logistics.transfers.col.load') },
        cell: c => (
          <TextCell>
            {t('logistics.transfers.load', {
              pallets: t('logistics.common.pallets', { count: c.row.original.pallets }),
              weight: formatQuantity(c.row.original.weightKg, 'kg'),
            })}
          </TextCell>
        ),
      }),
      col.accessor('dueDate', {
        header: t('logistics.transfers.col.due'),
        meta: { width: '115px' },
        cell: c => <TextCell>{fmt.shortDate(c.getValue())}</TextCell>,
      }),
      col.display({
        id: 'trip',
        header: t('logistics.transfers.col.trip'),
        meta: { label: t('logistics.transfers.col.trip'), width: '190px' },
        cell: c => {
          const tr = c.row.original;
          if (!tr.tripId) return <TextCell className='text-muted-foreground'>{EMPTY_VALUE}</TextCell>;
          return (
            <TextCell>
              {tr.status === 'INSERTED'
                ? t('logistics.transfers.tripInserted', { trip: tr.tripId, from: tr.stopFrom, to: tr.stopTo })
                : t('logistics.transfers.tripProposal', { trip: tr.tripId })}
            </TextCell>
          );
        },
      }),
      col.accessor('price', {
        header: t('logistics.transfers.col.price'),
        meta: { type: 'number', width: '100px' },
        cell: c => <NumberCell>{c.getValue() === null ? EMPTY_VALUE : formatMoney(c.getValue())}</NumberCell>,
      }),
      col.accessor('status', {
        header: t('logistics.transfers.col.status'),
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='poolTransfer' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => {
          const open = expanded.has(c.row.original.id);
          return (
            <ActionsCell
              actions={[
                {
                  label: open ? t('logistics.transfers.collapse') : t('logistics.transfers.expand'),
                  icon: open ? ChevronUp : ChevronDown,
                  onSelect: () => toggle(c.row.original.id),
                },
              ]}
            />
          );
        },
      }),
    ],
    [t, fmt, expanded, toggle]
  );

  const insertedToday = transfers.filter(tr => tr.status === 'INSERTED' && tr.insertedAt?.startsWith(OPS_TODAY));
  const notInsertable = transfers.filter(tr => tr.status === 'NOT_INSERTABLE');
  const pooled = transfers.filter(tr => tr.status !== 'INSERTED');
  const monthName = new Intl.DateTimeFormat(intlLocale(i18n.language as 'pl'), { month: 'long' }).format(
    new Date(`${OPS_TODAY}T12:00:00`)
  );
  const kpi = { loading: query.isLoading, error: query.isError, onRetry: () => void query.refetch() };

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      <ListPage
        header={{
          eyebrow: <BackLink to={lp('/planner')}>{t('logistics.transfers.back')}</BackLink>,
          title: t('logistics.transfers.title'),
          subtitle: data
            ? t('logistics.transfers.subtitle', { number: data.nextRun.number, time: data.nextRun.time })
            : undefined,
        }}
        above={
          <>
            {isScenario('notInsertable') && notInsertable.length > 0 ? (
              <Alert tone='danger' layout='banner'>
                <CircleAlert aria-hidden />
                <AlertTitle>{t('logistics.transfers.bannerTitle')}</AlertTitle>
                <AlertDescription>
                  {t('logistics.transfers.bannerBody', { numbers: notInsertable.map(tr => tr.number).join(', ') })}
                </AlertDescription>
              </Alert>
            ) : null}
            <KpiGrid label={t('logistics.transfers.kpiLabel')}>
              <KpiCard
                label={t('logistics.transfers.inPool')}
                icon={Boxes}
                {...kpi}
                value={formatNumber(pooled.length)}
                comparison={t('logistics.transfers.inPoolComparison', {
                  ldm: formatNumber(pooled.reduce((sum, tr) => sum + tr.ldm, 0), { maximumFractionDigits: 1 }),
                })}
              />
              <KpiCard
                label={t('logistics.transfers.insertedToday')}
                icon={RouteIcon}
                {...kpi}
                value={formatNumber(insertedToday.length)}
                comparison={insertedToday.map(tr => tr.tripId).join(', ') || undefined}
              />
              <KpiCard
                label={t('logistics.transfers.revenue')}
                icon={Banknote}
                {...kpi}
                value={data ? formatMoney(data.revenue) : null}
                comparison={monthName}
              />
              <KpiCard
                label={t('logistics.transfers.notInsertable')}
                icon={TriangleAlert}
                {...kpi}
                value={formatNumber(notInsertable.length)}
                comparison={notInsertable.length ? t('logistics.transfers.notInsertableComparison') : undefined}
              />
            </KpiGrid>
          </>
        }
        table={{
          label: t('logistics.transfers.label'),
          columns,
          data: transfers,
          getRowId: tr => tr.id,
          loading: query.isLoading,
          loadingRows: 3,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: tr => toggle(tr.id),
          renderSubRow: row => {
            const tr = row.original;
            if (!expanded.has(tr.id)) return null;
            if (tr.status === 'NOT_INSERTABLE')
              return (
                <div className='px-4 py-3'>
                  <Alert tone='danger'>
                    <TriangleAlert aria-hidden />
                    <AlertTitle>{t('logistics.transfers.notInsertableTitle')}</AlertTitle>
                    <AlertDescription>{t('logistics.transfers.notInsertableBody')}</AlertDescription>
                  </Alert>
                </div>
              );
            return (
              <p className='type-body bg-muted/40 px-4 py-3 text-muted-foreground'>
                {tr.status === 'INSERTED'
                  ? t('logistics.transfers.insertedDetail', {
                      time: tr.insertedAt ? formatTime(tr.insertedAt) : EMPTY_VALUE,
                      trip: tr.tripId,
                      from: tr.stopFrom,
                      to: tr.stopTo,
                    })
                  : t('logistics.transfers.proposalDetail', { trip: tr.tripId, number: data?.nextRun.number })}
              </p>
            );
          },
          empty: <EmptyState size='inline' icon={Inbox} title={t('logistics.transfers.empty')} />,
        }}
      />
      <InfoNote icon={Info}>{t('logistics.transfers.note')}</InfoNote>
    </div>
  );
}
