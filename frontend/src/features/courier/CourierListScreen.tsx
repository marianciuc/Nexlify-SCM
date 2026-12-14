import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { PackageCheck, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  COURIER_STATUSES,
  useCourierConfigQuery,
  useCourierListQuery,
  useCourierUsageQuery,
  type CourierStatus,
  type CourierView,
} from '@/api/logistics/courier';
import { MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { type ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns';

import { useCourierAccess } from './access';
import { destinationOf, providerLabel } from './courier-meta';
import { CourierStatusChip } from './CourierStatusChip';
import { CreateParcelDialog } from './CreateParcelDialog';

const col = createColumnHelper<CourierView>();

/** "Kurierzy" (/supplier/couriers): parcels of the company with a status filter and "Nowa przesyłka". */
export function CourierListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const allowed = useCourierAccess();
  const [status, setStatus] = React.useState<CourierStatus | ''>('');
  const [creating, setCreating] = React.useState(false);
  const config = useCourierConfigQuery(allowed);
  const query = useCourierListQuery({ status, limit: 100 }, allowed);
  const usage = useCourierUsageQuery(undefined, allowed);

  const rows = query.data ?? [];
  const open = React.useCallback((id: string) => void navigate({ to: '/supplier/couriers/$id', params: { id } }), [navigate]);

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        header: t('courier.list.col.number'),
        meta: { type: 'mono', width: '170px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('receiverName', {
        header: t('courier.list.col.receiver'),
        meta: { label: t('courier.list.col.receiver'), mobile: 'subtitle' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.display({
        id: 'destination',
        header: t('courier.list.col.destination'),
        meta: { label: t('courier.list.col.destination') },
        cell: c => (
          <TextCell>
            {t(`courier.service.${c.row.original.service}`)} · {destinationOf(c.row.original)}
          </TextCell>
        ),
      }),
      col.display({
        id: 'source',
        header: t('courier.list.col.source'),
        meta: { label: t('courier.list.col.source'), width: '170px' },
        cell: c => (
          <TextCell>{[t(`courier.sourceShort.${c.row.original.sourceType}`), c.row.original.sourceNumber].filter(Boolean).join(' ')}</TextCell>
        ),
      }),
      col.accessor('trackingNumber', {
        header: t('courier.list.col.tracking'),
        meta: { label: t('courier.list.col.tracking'), width: '170px' },
        cell: c => <MonoCell>{c.getValue() ?? '—'}</MonoCell>,
      }),
      col.accessor('createdAt', {
        header: t('courier.list.col.created'),
        meta: { label: t('courier.list.col.created'), width: '150px' },
        cell: c => <TextCell>{formatDateTime(c.getValue())}</TextCell>,
      }),
      col.accessor('status', {
        header: t('courier.list.col.status'),
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <CourierStatusChip status={c.getValue()} />
          </StatusCell>
        ),
      }),
    ],
    [t]
  );

  const active: ActiveFilter[] = status
    ? [{ id: 'status', label: `${t('courier.list.status')}: ${t(`status.courier.${status}`)}`, onRemove: () => setStatus('') }]
    : [];

  if (!allowed) {
    return (
      <ListPage
        header={{ title: t('courier.title') }}
        table={{
          label: t('courier.list.label'),
          columns,
          data: [],
          getRowId: p => p.id,
          empty: <EmptyState size='inline' icon={PackageCheck} title={t('courier.list.noAccess')} />,
        }}
      />
    );
  }

  return (
    <>
      <ListPage
        header={{
          title: t('courier.title'),
          subtitle: config.data
            ? t('courier.subtitle', { provider: providerLabel(t, config.data.provider) })
            : t('courier.subtitlePlain'),
          actions: (
            <Button onClick={() => setCreating(true)}>
              <Plus aria-hidden />
              {t('courier.list.new')}
            </Button>
          ),
        }}
        above={
          config.data?.simulation ? (
            <div data-testid='courier-simulation-notice'>
              <Notice tone='info' layout='inline' title={t('courier.simulation.badge')}>
                {t('courier.simulation.listHint')}
              </Notice>
            </div>
          ) : usage.data ? (
            <p className='type-caption text-muted-foreground' data-testid='courier-usage'>
              {t('courier.list.usage', { labels: usage.data.labels, amount: formatMoney(usage.data.amount, { currency: usage.data.currency }) })}
            </p>
          ) : null
        }
        filters={{
          filters: (
            <FacetMenu
              label={t('courier.list.status')}
              allLabel={t('courier.list.allStatuses')}
              value={status}
              onValueChange={v => setStatus(v as CourierStatus | '')}
              options={COURIER_STATUSES.map(s => ({ value: s, label: t(`status.courier.${s}`) }))}
            />
          ),
          activeFilters: active,
          onClearAll: () => setStatus(''),
          resultCount: status ? rows.length : undefined,
        }}
        table={{
          label: t('courier.list.label'),
          columns,
          data: rows,
          getRowId: p => p.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: p => open(p.id),
          empty: status ? (
            <EmptyState
              size='inline'
              icon={PackageCheck}
              title={t('courier.list.emptyFiltered')}
              actions={
                <Button variant='outline' onClick={() => setStatus('')}>
                  {t('components.filterBar.clear')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='inline' icon={PackageCheck} title={t('courier.list.empty')} description={t('courier.list.emptyBody')} />
          ),
        }}
      />
      <CreateParcelDialog open={creating} onOpenChange={setCreating} onCreated={p => open(p.id)} />
    </>
  );
}
