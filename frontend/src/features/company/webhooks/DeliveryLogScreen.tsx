import { createColumnHelper } from '@tanstack/react-table';
import type { RowSelectionState } from '@tanstack/react-table';
import { Check, CircleX, ListFilter, RefreshCw, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { WEBHOOK_EVENTS, useResendDeliveryMutation, useWebhookDeliveriesQuery, type WebhookDelivery, type WebhookDeliveryStatus } from '@/api/company';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { StatusChip, type StatusTone } from '@/components/status';
import { Button } from '@/components/ui/button';
import { BackLink } from '@/features/supplier/common';
import { formatDateTime, formatNumber, formatTime } from '@/lib/format';
import { ListPage } from '@/patterns';

import { companyError } from '../common';

const STATUS_CHIP: Record<WebhookDeliveryStatus, { tone: StatusTone; icon: LucideIcon }> = {
  DELIVERED: { tone: 'success', icon: Check },
  RETRYING: { tone: 'warning', icon: RefreshCw },
  FAILED: { tone: 'danger', icon: CircleX },
};
const STATUSES: WebhookDeliveryStatus[] = ['DELIVERED', 'RETRYING', 'FAILED'];
const PERIOD_DAYS: Record<string, number> = { '1': 1, '7': 7, '30': 30 };

const column = createColumnHelper<WebhookDelivery>();

/** SCR-811 Log dostaw webhooków (`/company/integrations/webhooks/$id/log`, OWN); `$id` = `all` for every subscription. */
export function DeliveryLogScreen({ webhookId }: { webhookId: string }) {
  const { t } = useTranslation();
  const query = useWebhookDeliveriesQuery(webhookId);
  const resend = useResendDeliveryMutation();
  const [q, setQ] = React.useState('');
  const [status, setStatus] = React.useState('');
  const [event, setEvent] = React.useState('');
  const [period, setPeriod] = React.useState('7');
  const [view, setView] = React.useState('all');
  const [selection, setSelection] = React.useState<RowSelectionState>({});

  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => {
    const needle = q.trim().toLowerCase();
    // The demo log is dated relative to its newest entry, so "last 7 days" keeps showing the Figma rows.
    const newest = all.reduce((max, d) => Math.max(max, Date.parse(d.at)), 0);
    const since = newest - (PERIOD_DAYS[period] ?? 7) * 86_400_000;
    return all.filter(
      (d) =>
        (!needle || d.event.toLowerCase().includes(needle) || d.url.toLowerCase().includes(needle)) &&
        (!status || d.status === status) &&
        (!event || d.event === event) &&
        (view === 'all' || d.status !== 'DELIVERED') &&
        Date.parse(d.at) >= since
    );
  }, [all, q, status, event, period, view]);

  const { mutateAsync: resendOne, isPending } = resend;
  const resendMany = React.useCallback(
    async (ids: string[]) => {
      try {
        for (const id of ids) await resendOne(id);
        setSelection({});
        toast.success(t('company.deliveryLog.resent', { count: ids.length }));
      } catch (error) {
        toast.error(companyError(t, error)?.title ?? t('company.errors.generic.title'));
      }
    },
    [resendOne, t]
  );

  const columns = React.useMemo<DataTableColumn<WebhookDelivery>[]>(
    () => [
      column.accessor('at', {
        header: t('company.deliveryLog.columns.time'),
        cell: (info) => <TextCell>{formatDateTime(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '170px', mobile: 'subtitle' },
      }),
      column.accessor('event', {
        header: t('company.deliveryLog.columns.event'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '190px', mobile: 'title' },
      }),
      column.accessor('url', {
        header: t('company.deliveryLog.columns.url'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
      }),
      column.accessor('code', {
        header: t('company.deliveryLog.columns.code'),
        cell: (info) => <NumberCell>{info.getValue() ?? '—'}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '70px' },
      }),
      column.display({
        id: 'attempt',
        header: t('company.deliveryLog.columns.attempt'),
        cell: (info) => {
          const d = info.row.original;
          return <TextCell>{d.status === 'DELIVERED' && d.attempt === 1 ? '1' : t('company.deliveryLog.attempt', { attempt: d.attempt, max: d.maxAttempts })}</TextCell>;
        },
        enableSorting: false,
        meta: { width: '80px', label: t('company.deliveryLog.columns.attempt') },
      }),
      column.accessor('durationMs', {
        header: t('company.deliveryLog.columns.duration'),
        cell: (info) => <NumberCell>{info.getValue() === null ? '—' : `${formatNumber(info.getValue())} ms`}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '100px' },
      }),
      column.accessor('status', {
        header: t('company.deliveryLog.columns.status'),
        cell: (info) => {
          const d = info.row.original;
          const chip = STATUS_CHIP[d.status];
          const label =
            d.status === 'RETRYING'
              ? d.nextAttemptAt
                ? t('company.deliveryLog.status.RETRYING', { time: formatTime(d.nextAttemptAt) })
                : t('company.deliveryLog.status.RETRYING_plain')
              : t(`company.deliveryLog.status.${d.status}`);
          return <StatusChip tone={chip.tone} icon={chip.icon} label={label} data-delivery-status={d.status} />;
        },
        enableSorting: false,
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('company.deliveryLog.resend'), icon: RefreshCw, disabled: isPending, onSelect: () => void resendMany([info.row.original.id]) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [isPending, resendMany, t]
  );

  const selectedIds = rows.filter((d) => selection[d.id]).map((d) => d.id);
  const filtered = Boolean(q || status || event || view !== 'all' || period !== '7');
  const clear = () => {
    setQ('');
    setStatus('');
    setEvent('');
    setPeriod('7');
    setView('all');
  };

  return (
    <ListPage
      header={{
        eyebrow: <BackLink to='/company/integrations/webhooks'>{t('company.deliveryLog.back')}</BackLink>,
        title: t('company.deliveryLog.title'),
        subtitle: t('company.deliveryLog.subtitle'),
        actions: (
          <Button
            variant='outline'
            loading={isPending}
            disabled={selectedIds.length === 0}
            title={selectedIds.length === 0 ? t('company.deliveryLog.resendHint') : undefined}
            onClick={() => void resendMany(selectedIds)}
          >
            <RefreshCw aria-hidden />
            {t('company.deliveryLog.resend')}
          </Button>
        ),
      }}
      filters={{
        search: { value: q, onChange: setQ, placeholder: t('company.deliveryLog.filters.search') },
        filters: (
          <>
            <FacetMenu
              label={t('company.deliveryLog.filters.status')}
              renderTriggerLabel={(o) => (o ? `${t('company.deliveryLog.filters.status')}: ${String(o.label)}` : t('company.deliveryLog.filters.statusAll'))}
              allLabel={t('company.deliveryLog.filters.all')}
              options={STATUSES.map((s) => ({ value: s, label: t(s === 'RETRYING' ? 'company.deliveryLog.status.RETRYING_plain' : `company.deliveryLog.status.${s}`) }))}
              value={status}
              onValueChange={setStatus}
            />
            <FacetMenu
              label={t('company.deliveryLog.filters.event')}
              allLabel={t('company.deliveryLog.filters.all')}
              options={WEBHOOK_EVENTS.map((e) => ({ value: e, label: e }))}
              value={event}
              onValueChange={setEvent}
            />
            <FacetMenu
              label={t('company.deliveryLog.filters.period')}
              renderTriggerLabel={(o) => o?.label ?? t('company.deliveryLog.filters.period7')}
              options={[
                { value: '1', label: t('company.deliveryLog.filters.period1') },
                { value: '7', label: t('company.deliveryLog.filters.period7') },
                { value: '30', label: t('company.deliveryLog.filters.period30') },
              ]}
              value={period}
              onValueChange={(value) => setPeriod(value || '7')}
            />
          </>
        ),
        trailing: (
          <FacetMenu
            variant='ghost'
            align='end'
            icon={ListFilter}
            label={t('company.deliveryLog.filters.view')}
            renderTriggerLabel={(o) => `${t('company.deliveryLog.filters.view')}: ${String(o?.label ?? t('company.deliveryLog.filters.viewAll'))}`}
            options={[
              { value: 'all', label: t('company.deliveryLog.filters.viewAll') },
              { value: 'problems', label: t('company.deliveryLog.filters.viewProblems') },
            ]}
            value={view}
            onValueChange={(value) => setView(value || 'all')}
          />
        ),
      }}
      table={{
        label: t('company.deliveryLog.tableLabel'),
        columns,
        data: rows,
        getRowId: (row) => row.id,
        selectable: true,
        rowSelection: selection,
        onRowSelectionChange: setSelection,
        showColumnsMenu: true,
        loading: query.isLoading,
        loadingRows: 4,
        error: query.isError ? { title: t('company.deliveryLog.loadError'), onRetry: () => void query.refetch() } : null,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('company.deliveryLog.emptyFilteredTitle')}
            actions={
              <Button variant='outline' size='sm' onClick={clear}>
                {t('company.deliveryLog.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('company.deliveryLog.emptyTitle')} />
        ),
      }}
    />
  );
}
