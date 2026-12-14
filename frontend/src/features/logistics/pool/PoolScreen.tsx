import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  ChevronDown,
  ChevronUp,
  Copy,
  Inbox,
  ListFilter,
  Route as RouteIcon,
  Send,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  planningDefaultDate,
  usePlanningSettingsQuery,
  usePoolListQuery,
  type PoolListShipment,
} from '@/api/logistics';
import { DataPagination } from '@/components/data/DataPagination';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { useCourierAccess } from '@/features/courier/access';
import { CreateParcelDialog } from '@/features/courier/CreateParcelDialog';
import { poolRowDraft } from '@/features/courier/pool-prefill';
import { formatDeliveryWindow, formatQuantity, formatTime } from '@/lib/format';
import { ListPage } from '@/patterns';

import { useStartRun } from '../planner/useStartRun';
import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';
import { shipmentSource } from '../shared/shipment-source';

type View = 'all' | 'ready' | 'waiting' | 'planned';
const VIEW_STATUS: Record<View, PoolListShipment['status'] | null> = {
  all: null,
  ready: 'READY_FOR_PLANNING',
  waiting: 'AWAITING_READINESS',
  planned: 'PLANNED',
};
const RISKS = ['LOW', 'MEDIUM', 'HIGH'] as const;
const PAGE_SIZES = [10, 25, 50];

const col = createColumnHelper<PoolListShipment>();

/** Minutes until the next daily run (`HH:mm`, Europe/Warsaw ≈ browser zone in the demo). */
function minutesUntil(runTime: string, now = new Date()) {
  const [h, m] = runTime.split(':').map(Number);
  const next = new Date(now);
  next.setHours(h ?? 15, m ?? 0, 0, 0);
  if (next <= now) next.setDate(next.getDate() + 1);
  return Math.round((next.getTime() - now.getTime()) / 60000);
}

/**
 * SCR-404 Pula przesyłek (/logistics/pool): shipments with status (7), HU, weight, window and delivery risk;
 * filters by date and seller (82). A row expands its HUs (84 SCR-404.01).
 */
export function PoolScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = usePoolListQuery();
  const settings = usePlanningSettingsQuery();
  // WS-7: a seller-carried marketplace shipment waiting in the pool can go by courier instead
  const couriers = useCourierAccess() && partner;
  const [courierRow, setCourierRow] = React.useState<PoolListShipment | null>(null);
  const { start, pending, blocked, blockedUntil } = useStartRun();
  const [search, setSearch] = React.useState('');
  const [date, setDate] = React.useState('');
  const [seller, setSeller] = React.useState('');
  const [risk, setRisk] = React.useState('');
  const [view, setView] = React.useState<View>('all');
  const [expanded, setExpanded] = React.useState<Set<string>>(() => new Set());
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(10);

  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const dates = [...new Set(all.map(s => s.poolDate))].sort();
  const sellers = [...new Set(all.map(s => s.sender))].sort();

  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    const status = VIEW_STATUS[view];
    return all.filter(
      s =>
        (!q || [s.number, s.sender, s.receiver].some(v => v.toLowerCase().includes(q))) &&
        (!date || s.poolDate === date) &&
        (!seller || s.sender === seller) &&
        (!risk || s.risk === risk) &&
        (!status || s.status === status)
    );
  }, [all, search, date, seller, risk, view]);
  React.useEffect(() => setPage(1), [search, date, seller, risk, view]);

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
        header: t('logistics.pool.col.shipment'),
        meta: { type: 'mono', width: '170px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      ...(partner
        ? [
            col.display({
              id: 'source',
              header: t('transport.source.col'),
              meta: { label: t('transport.source.col'), width: '170px' },
              cell: c => {
                const source = shipmentSource(c.row.original);
                return (
                  <TextCell>
                    {(source.kind === 'TRANSFER'
                      ? t('logistics.transfers.col.transfer')
                      : t(`transport.source.${source.kind}`, { number: source.reference ?? '' })
                    ).trim()}
                  </TextCell>
                );
              },
            }),
          ]
        : []),
      col.display({
        id: 'route',
        header: t('logistics.pool.col.route'),
        meta: { label: t('logistics.pool.col.route'), mobile: 'subtitle' },
        cell: c => (
          <TextCell>
            {t('logistics.pool.parties', { sender: c.row.original.sender, receiver: c.row.original.receiver })}
          </TextCell>
        ),
      }),
      col.display({
        id: 'load',
        header: t('logistics.pool.col.load'),
        meta: { label: t('logistics.pool.col.load'), width: '130px' },
        cell: c => (
          <TextCell>
            {t('logistics.pool.load', {
              hu: c.row.original.hu,
              weight: formatQuantity(c.row.original.weightKg, 'kg'),
            })}
          </TextCell>
        ),
      }),
      col.display({
        id: 'window',
        header: t('logistics.pool.col.window'),
        meta: { label: t('logistics.pool.col.window'), width: '170px' },
        cell: c => <TextCell>{formatDeliveryWindow(c.row.original.windowFrom, c.row.original.windowTo)}</TextCell>,
      }),
      col.accessor('status', {
        header: t('logistics.pool.col.status'),
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip
              machine='shipment'
              status={c.getValue()}
              label={t(`logistics.opsStatus.pool.${c.getValue()}`)}
            />
          </StatusCell>
        ),
      }),
      col.accessor('risk', {
        header: t('logistics.pool.col.risk'),
        meta: { type: 'status', width: '120px' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='deliveryRisk' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => {
          const s = c.row.original;
          const open = expanded.has(s.id);
          return (
            <ActionsCell
              actions={[
                {
                  label: open ? t('logistics.pool.collapse') : t('logistics.pool.expand'),
                  icon: open ? ChevronUp : ChevronDown,
                  onSelect: () => toggle(s.id),
                },
                {
                  label: t('logistics.common.copyNumber'),
                  icon: Copy,
                  onSelect: () => {
                    void navigator.clipboard?.writeText(s.number);
                    toast.success(t('logistics.common.copied', { value: s.number }));
                  },
                },
                ...(couriers && s.kind === 'ORDER' && s.status === 'READY_FOR_PLANNING'
                  ? [
                      {
                        label: t('courier.pool.send'),
                        icon: Send,
                        onSelect: () => setCourierRow(s),
                      },
                    ]
                  : []),
                ...(s.risk !== 'LOW' && !partner
                  ? [
                      {
                        label: t('logistics.pool.showAtRisk'),
                        icon: TriangleAlert,
                        onSelect: () => void navigate({ to: lp('/at-risk') }),
                      },
                    ]
                  : []),
              ]}
            />
          );
        },
      }),
    ],
    [t, expanded, toggle, navigate, lp, partner, couriers]
  );

  const active: ActiveFilter[] = [
    ...(date
      ? [{ id: 'date', label: `${t('logistics.pool.date')}: ${fmt.shortDate(date)}`, onRemove: () => setDate('') }]
      : []),
    ...(seller ? [{ id: 'seller', label: `${t('logistics.pool.seller')}: ${seller}`, onRemove: () => setSeller('') }] : []),
    ...(risk
      ? [
          {
            id: 'risk',
            label: `${t('logistics.pool.risk')}: ${t(`status.deliveryRisk.${risk}`)}`,
            onRemove: () => setRisk(''),
          },
        ]
      : []),
  ];
  const filtered = active.length > 0 || search.trim() !== '' || view !== 'all';
  const clearAll = () => {
    setDate('');
    setSeller('');
    setRisk('');
    setSearch('');
    setView('all');
  };

  const runTime = settings.data?.runTime ?? '15:00';
  const planDate = date || dates.find(d => all.some(s => s.poolDate === d && s.status === 'READY_FOR_PLANNING')) || planningDefaultDate();
  const readyCount = all.filter(s => s.poolDate === planDate && s.status === 'READY_FOR_PLANNING').length;

  return (
    <>
    <ListPage
      header={{
        title: t('logistics.pool.title'),
        subtitle: partner
          ? t('logistics.pool.subtitlePartner')
          : t('logistics.pool.subtitle', { time: runTime, countdown: fmt.duration(minutesUntil(runTime)) }),
        actions: (
          <>
            {blocked && blockedUntil ? (
              <span role='status' data-testid='run-too-soon-hint' className='type-caption self-center text-muted-foreground'>
                {t('logistics.planner.tooSoonHint', { time: formatTime(blockedUntil) })}
              </span>
            ) : null}
            <Button onClick={() => void start(planDate)} loading={pending} disabled={(!query.isLoading && readyCount === 0) || blocked}>
              <RouteIcon aria-hidden />
              {t('logistics.pool.run')}
            </Button>
          </>
        ),
      }}
      table={{
        label: t('logistics.pool.label'),
        columns,
        data: rows.slice((page - 1) * pageSize, page * pageSize),
        getRowId: s => s.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: s => toggle(s.id),
        renderSubRow: row =>
          expanded.has(row.original.id) ? (
            <div className='flex flex-col gap-2 bg-muted/40 px-4 py-3'>
              <p className='type-caption-strong text-muted-foreground'>{t('logistics.pool.units')}</p>
              {row.original.units.length && row.original.status !== 'AWAITING_READINESS' ? (
                <ul className='grid gap-1 sm:grid-cols-2'>
                  {row.original.units.map(u => (
                    <li key={u.sscc} className='type-body flex flex-wrap gap-x-3 text-foreground'>
                      <span className='type-mono'>{u.sscc}</span>
                      <span className='text-muted-foreground'>
                        {t('logistics.pool.unit', { kind: u.kind, weight: formatQuantity(u.weightKg, 'kg') })}
                      </span>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className='type-body text-muted-foreground'>{t('logistics.pool.unitsPending')}</p>
              )}
            </div>
          ) : null,
        toolbar: table => (
          <FilterBar
            search={{ value: search, onChange: setSearch, placeholder: t('logistics.pool.search') }}
            filters={
              <>
                <FacetMenu
                  label={t('logistics.pool.date')}
                  allLabel={t('logistics.pool.all')}
                  value={date}
                  onValueChange={setDate}
                  options={dates.map(d => ({ value: d, label: fmt.shortDate(d) }))}
                />
                <FacetMenu
                  label={t('logistics.pool.seller')}
                  allLabel={t('logistics.pool.all')}
                  value={seller}
                  onValueChange={setSeller}
                  options={sellers.map(s => ({ value: s, label: s }))}
                />
                <FacetMenu
                  label={t('logistics.pool.risk')}
                  allLabel={t('logistics.pool.all')}
                  value={risk}
                  onValueChange={setRisk}
                  options={RISKS.map(r => ({ value: r, label: t(`status.deliveryRisk.${r}`) }))}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  label={t('logistics.pool.viewLabel')}
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  value={view}
                  onValueChange={v => setView((v || 'all') as View)}
                  options={(Object.keys(VIEW_STATUS) as View[]).map(v => ({
                    value: v,
                    label: t(`logistics.pool.views.${v}`),
                  }))}
                  renderTriggerLabel={o => t('logistics.pool.view', { name: o?.label ?? t('logistics.pool.views.all') })}
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
            activeFilters={active}
            onClearAll={clearAll}
            resultCount={filtered ? rows.length : undefined}
          />
        ),
        footer:
          rows.length > 0 ? (
            <DataPagination
              page={page}
              pageSize={pageSize}
              total={rows.length}
              onPageChange={setPage}
              onPageSizeChange={size => {
                setPageSize(size);
                setPage(1);
              }}
              pageSizeOptions={PAGE_SIZES}
              itemLabel={t('logistics.pool.itemLabel')}
            />
          ) : undefined,
        empty: filtered ? (
          <EmptyState
            size='inline'
            icon={Inbox}
            title={t('logistics.pool.emptyFiltered')}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t('components.filterBar.clear')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='inline' icon={Inbox} title={t('logistics.pool.empty')} />
        ),
      }}
    />
    {couriers ? (
      <CreateParcelDialog
        open={courierRow !== null}
        onOpenChange={next => {
          if (!next) setCourierRow(null);
        }}
        initial={courierRow ? poolRowDraft(courierRow) : undefined}
        sourceLabel={courierRow ? t('courier.pool.source', { number: courierRow.number }) : undefined}
        onCreated={parcel => void navigate({ to: '/supplier/couriers/$id', params: { id: parcel.id } })}
      />
    ) : null}
    </>
  );
}
