import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CalendarDays, ChevronDown, Eye, Inbox, ListFilter, Map as MapIcon, UserX, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useKursyQuery, type Trip, type TripStatus } from '@/api/logistics';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
} from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { statusCodes } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { ListPage } from '@/patterns';

import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';

type View = 'all' | 'active' | 'done';
const VIEW_STATUSES: Record<View, TripStatus[] | null> = {
  all: null,
  active: ['DRAFT', 'APPROVED', 'IN_PROGRESS'],
  done: ['COMPLETED', 'CANCELLED'],
};

const col = createColumnHelper<Trip>();

const progressOf = (trip: Trip) => {
  const done = trip.stops.filter(s => s.status !== 'PENDING').length;
  return trip.stops.length ? done / trip.stops.length : 0;
};

/** SCR-405 Kursy (/logistics/routes): trips with date, vehicle, driver, status, stops, progress (82). */
export function TripsListScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = useKursyQuery();
  const [search, setSearch] = React.useState('');
  const [dates, setDates] = React.useState<string[]>([]);
  const [statuses, setStatuses] = React.useState<TripStatus[]>([]);
  const [depots, setDepots] = React.useState<string[]>([]);
  const [view, setView] = React.useState<View>('all');

  const trips = React.useMemo(() => query.data ?? [], [query.data]);
  const dateOptions = [...new Set(trips.map(trip => trip.date))]
    .sort()
    .map(d => ({ value: d, label: fmt.shortDate(d) }));
  const depotOptions = [...new Set(trips.map(trip => trip.depot).filter(Boolean))]
    .sort()
    .map(d => ({ value: d, label: d }));
  const statusLabel = (s: TripStatus) => t(`status.trip.${s}`);

  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    const allowed = VIEW_STATUSES[view];
    return trips.filter(
      trip =>
        (!q || [trip.id, trip.plate, trip.driver ?? ''].some(v => v.toLowerCase().includes(q))) &&
        (dates.length === 0 || dates.includes(trip.date)) &&
        (statuses.length === 0 || statuses.includes(trip.status)) &&
        (depots.length === 0 || depots.includes(trip.depot)) &&
        (!allowed || allowed.includes(trip.status))
    );
  }, [trips, search, dates, statuses, depots, view]);

  const open = React.useCallback(
    (trip: Trip) =>
      void navigate({ to: lp('/routes/$routeId'), params: { routeId: trip.id } }),
    [navigate, lp]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('id', {
        header: t('logistics.kursy.col.trip'),
        meta: { type: 'mono', width: '110px', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('date', {
        header: t('logistics.kursy.col.date'),
        meta: { width: '120px' },
        cell: c => <TextCell>{fmt.shortDate(c.getValue())}</TextCell>,
      }),
      col.display({
        id: 'vehicle',
        header: t('logistics.kursy.col.vehicle'),
        meta: { label: t('logistics.kursy.col.vehicle'), width: '180px', mobile: 'subtitle' },
        cell: c => (
          <TextCell>
            {t('logistics.kursy.vehicleValue', {
              plate: c.row.original.plate,
              type: t(`logistics.common.vehicleType.${c.row.original.vehicleType}`),
            })}
          </TextCell>
        ),
      }),
      col.accessor('driver', {
        header: t('logistics.kursy.col.driver'),
        cell: c => (
          <span className='flex min-w-0 items-center gap-2'>
            <TextCell className={c.getValue() ? undefined : 'text-muted-foreground'}>
              {c.getValue() ?? t('logistics.kursy.noDriver')}
            </TextCell>
            {c.row.original.driverInactive ? (
              <StatusChip tone='warning' icon={UserX} label={t('transport.trips.driverInactive')} />
            ) : null}
          </span>
        ),
      }),
      col.display({
        id: 'stops',
        header: t('logistics.kursy.col.stops'),
        meta: { type: 'number', label: t('logistics.kursy.col.stops'), width: '80px' },
        cell: c => <NumberCell>{c.row.original.stops.length}</NumberCell>,
      }),
      col.accessor('status', {
        header: t('logistics.kursy.col.status'),
        meta: { type: 'status', width: '150px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='trip' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.display({
        id: 'progress',
        header: t('logistics.kursy.col.progress'),
        meta: { label: t('logistics.kursy.col.progress'), width: '90px' },
        cell: c => <TextCell>{fmt.percent(progressOf(c.row.original))}</TextCell>,
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              { label: t('logistics.kursy.open'), icon: Eye, onSelect: () => open(c.row.original) },
            ]}
          />
        ),
      }),
    ],
    [t, fmt, open]
  );

  const active: ActiveFilter[] = [
    ...(dates.length
      ? [
          {
            id: 'date',
            label: t('logistics.kursy.chip.date', { value: dates.map(fmt.shortDate).join(', ') }),
            onRemove: () => setDates([]),
          },
        ]
      : []),
    ...(statuses.length
      ? [
          {
            id: 'status',
            label: t('logistics.kursy.chip.status', {
              value: statuses.map(statusLabel).join(', '),
            }),
            onRemove: () => setStatuses([]),
          },
        ]
      : []),
    ...(depots.length
      ? [
          {
            id: 'depot',
            label: t('logistics.kursy.chip.depot', { value: depots.join(', ') }),
            onRemove: () => setDepots([]),
          },
        ]
      : []),
  ];
  const filtered = active.length > 0 || search.trim() !== '' || view !== 'all';
  const clearAll = () => {
    setDates([]);
    setStatuses([]);
    setDepots([]);
    setSearch('');
    setView('all');
  };
  const dateRange =
    dateOptions.length > 1
      ? `${dateOptions[0]!.label.slice(0, 5)}–${dateOptions[dateOptions.length - 1]!.label}`
      : dateOptions[0]?.label;

  return (
    <ListPage
      header={{
        title: t('logistics.kursy.title'),
        subtitle: partner ? t('logistics.kursy.subtitlePartner') : t('logistics.kursy.subtitle'),
        actions: (
          <Link to={lp('/map')} className={buttonVariants({ variant: 'outline' })}>
            <MapIcon aria-hidden />
            {t('logistics.kursy.liveMap')}
          </Link>
        ),
      }}
      table={{
        label: t('logistics.kursy.label'),
        columns,
        data: rows,
        getRowId: trip => trip.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        toolbar: table => (
          <FilterBar
            search={{
              value: search,
              onChange: setSearch,
              placeholder: t('logistics.kursy.search'),
            }}
            filters={
              <>
                <FacetFilter
                  label={
                    dates.length || !dateRange
                      ? t('logistics.kursy.date')
                      : t('logistics.kursy.dateValue', { value: dateRange })
                  }
                  icon={CalendarDays}
                  options={dateOptions}
                  selected={dates}
                  onChange={setDates}
                />
                <FacetFilter
                  label={t('logistics.kursy.status')}
                  options={statusCodes('trip').map(s => ({ value: s, label: statusLabel(s) }))}
                  selected={statuses}
                  onChange={setStatuses}
                />
                <FacetFilter
                  label={t('logistics.kursy.depot')}
                  icon={Warehouse}
                  options={depotOptions}
                  selected={depots}
                  onChange={setDepots}
                />
              </>
            }
            trailing={
              <>
                <ChoiceMenu
                  menuLabel={t('logistics.kursy.viewLabel')}
                  value={view}
                  onChange={setView}
                  options={(Object.keys(VIEW_STATUSES) as View[]).map(v => ({
                    value: v,
                    label: t(`logistics.kursy.views.${v}`),
                  }))}
                  trigger={
                    <Button variant='ghost' size='sm' className='text-sm'>
                      <ListFilter aria-hidden />
                      {t('logistics.kursy.view', { name: t(`logistics.kursy.views.${view}`) })}
                      <ChevronDown aria-hidden />
                    </Button>
                  }
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
            activeFilters={active}
            onClearAll={clearAll}
            resultCount={filtered ? rows.length : undefined}
          />
        ),
        empty: filtered ? (
          <EmptyState
            size='inline'
            icon={Inbox}
            title={t('logistics.kursy.emptyFiltered')}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t('components.filterBar.clear')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='inline' icon={Inbox} title={t('logistics.kursy.empty')} />
        ),
      }}
    />
  );
}
