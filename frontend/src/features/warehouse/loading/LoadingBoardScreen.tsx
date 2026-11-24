import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  CalendarCheck,
  Check,
  Clock,
  CircleAlert,
  ExternalLink,
  Truck,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useConfirmDockSlotsMutation, useLoadingDayQuery, type DockBooking } from '@/api/warehouse';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DockTimeline, type DockSlot } from '@/components/domain/warehouse/DockTimeline';
import { EmptyState } from '@/components/feedback/EmptyState';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { getStatusMeta } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatTime, intlLocale, TIME_ZONE } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';

import { staticColumns } from '../shared/columns';
import { useWarehouseError } from '../shared/errors';
import { useNow } from '../shared/time';

import { RescheduleSlotDialog } from './RescheduleSlotDialog';

const col = createColumnHelper<DockBooking>();
const slotWindow = (b: { start: string; end: string }) =>
  `${formatTime(b.start)}–${formatTime(b.end)}`;

/** SCR-318 Załadunki (84 SCR-318.01 Potwierdź slot, .02 → DLG-315, .03 slot → SCR-319). */
export function LoadingBoardScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useLoadingDayQuery();
  const confirm = useConfirmDockSlotsMutation();
  const toError = useWarehouseError();
  const rescheduleDialog = useUrlDialog('DLG-315');
  const [rescheduleId, setRescheduleId] = React.useState<string | null>(null);
  const now = useNow(60_000);

  const day = query.data;
  const bookings = React.useMemo(() => day?.bookings ?? [], [day]);
  const trips = bookings.filter(b => b.tripNo).sort((a, b) => a.start.localeCompare(b.start));
  const proposed = trips.filter(b => b.status === 'PROPOSED');
  const movable = trips.filter(b => b.status === 'PROPOSED' || b.status === 'CONFIRMED');
  const toDeadline = day
    ? new Date(day.confirmBy).getTime() - now.getTime()
    : Number.POSITIVE_INFINITY;
  const locked = toDeadline <= 0;
  /** S1 (82 SCR-318): the last hour before the 18:00 confirmation deadline. */
  const nearDeadline = toDeadline > 0 && toDeadline <= 60 * 60_000;
  const dockLabel = (id: string) => day?.docks.find(d => d.id === id)?.label ?? id;
  const confirmError = toError(confirm.error);

  const openSlot = (id: string) =>
    void navigate({ to: '/supplier/loading/$slotId', params: { slotId: id } });
  const confirmSlots = (ids: string[]) =>
    confirm.mutate(
      { ids },
      { onSuccess: () => toast.success(t('warehouse.loading.confirmed', { count: ids.length })) }
    );
  const reschedule = (id: string | null) => {
    setRescheduleId(id);
    rescheduleDialog.openDialog();
  };

  const timelineSlots: DockSlot[] = bookings.map(b => ({
    id: b.id,
    dockId: b.dockId,
    start: b.start,
    end: b.end,
    label: `${b.documentNo} · ${t(`status.dockSlot.${b.status}`)}`,
    tone: getStatusMeta('dockSlot', b.status)?.tone ?? 'neutral',
  }));

  const columns: DataTableColumn<DockBooking>[] = staticColumns([
    col.display({
      id: 'time',
      header: t('warehouse.loading.columns.time'),
      meta: {
        label: t('warehouse.loading.columns.time'),
        mobile: 'title',
        width: '120px',
        cellClassName: 'tabular-nums',
      },
      cell: ({ row }) => slotWindow(row.original),
    }),
    col.accessor('dockId', {
      header: t('warehouse.loading.columns.dock'),
      meta: { label: t('warehouse.loading.columns.dock'), width: '90px' },
      cell: info => dockLabel(info.getValue()),
    }),
    col.accessor('tripNo', {
      header: t('warehouse.loading.columns.trip'),
      meta: {
        type: 'mono',
        label: t('warehouse.loading.columns.trip'),
        mobile: 'subtitle',
        width: '110px',
      },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.display({
      id: 'vehicle',
      header: t('warehouse.loading.columns.vehicle'),
      meta: { label: t('warehouse.loading.columns.vehicle') },
      cell: ({ row }) => (
        <TextCell>
          {row.original.vehicle
            ? `${row.original.vehicle.plate} · ${row.original.vehicle.type}`
            : '—'}
          {row.original.requestedWindow ? (
            <span className='type-caption ml-2 text-status-info-fg'>
              {t('warehouse.loading.requested', {
                window: slotWindow(row.original.requestedWindow),
              })}
            </span>
          ) : null}
        </TextCell>
      ),
    }),
    col.accessor('unitCount', {
      header: t('warehouse.loading.columns.units'),
      meta: { label: t('warehouse.loading.columns.units'), width: '110px' },
      cell: info => t('warehouse.common.pallets', { count: info.getValue() ?? 0 }),
    }),
    col.accessor('status', {
      header: t('warehouse.loading.columns.status'),
      meta: {
        type: 'status',
        label: t('warehouse.loading.columns.status'),
        mobile: 'trailing',
        width: '170px',
      },
      cell: info => (
        <StatusCell>
          <StatusChip machine='dockSlot' status={info.getValue()} />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '52px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            {
              label: t('warehouse.loading.open'),
              icon: ExternalLink,
              onSelect: () => openSlot(row.original.id),
            },
            ...(row.original.status === 'PROPOSED'
              ? [
                  {
                    label: t('warehouse.loading.confirmSlot'),
                    icon: Check,
                    onSelect: () => confirmSlots([row.original.id]),
                  },
                ]
              : []),
            ...(row.original.status === 'PROPOSED' || row.original.status === 'CONFIRMED'
              ? [
                  {
                    label: t('warehouse.loading.requestOther'),
                    icon: Clock,
                    onSelect: () => reschedule(row.original.id),
                  },
                ]
              : []),
          ]}
        />
      ),
    }),
  ]);

  const subtitle = day
    ? t('warehouse.loading.subtitle', {
        warehouse: day.warehouseCode,
        date: new Intl.DateTimeFormat(intlLocale(), {
          timeZone: TIME_ZONE,
          weekday: 'short',
          day: '2-digit',
          month: '2-digit',
          year: 'numeric',
        }).format(new Date(day.date)),
        plan: day.planNo,
      })
    : undefined;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        title={t('warehouse.loading.title')}
        subtitle={subtitle}
        actions={
          <>
            <Button
              variant='outline'
              onClick={() => reschedule(null)}
              disabled={movable.length === 0}
            >
              <Clock aria-hidden />
              {t('warehouse.loading.requestOther')}
            </Button>
            <Button
              onClick={() => confirmSlots(proposed.map(b => b.id))}
              disabled={proposed.length === 0}
              loading={confirm.isPending}
            >
              <Check aria-hidden />
              {t('warehouse.loading.confirmAll')}
            </Button>
          </>
        }
      />

      {query.isLoading ? (
        <StateFrame type='loading' loadingPreset='card' loadingCount={2} />
      ) : query.isError || !day ? (
        <StateFrame type='error' onRetry={() => void query.refetch()} />
      ) : (
        <>
          {confirmError ? (
            <Alert tone='danger' layout='banner'>
              <CircleAlert aria-hidden />
              <AlertTitle>{confirmError.title}</AlertTitle>
              <AlertDescription>{confirmError.description}</AlertDescription>
            </Alert>
          ) : proposed.length > 0 ? (
            locked ? (
              <Alert tone='danger' layout='banner'>
                <CircleAlert aria-hidden />
                <AlertTitle>{t('warehouse.errors.DOCK_SLOT_LOCKED.title')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.errors.DOCK_SLOT_LOCKED.description')}
                </AlertDescription>
              </Alert>
            ) : nearDeadline ? (
              <Alert tone='warning' layout='banner'>
                <TriangleAlert aria-hidden />
                <AlertTitle>{t('warehouse.loading.deadline.title')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.loading.deadline.description', { time: formatTime(day.confirmBy) })}
                </AlertDescription>
              </Alert>
            ) : (
              <Alert tone='warning'>
                <TriangleAlert aria-hidden />
                <AlertTitle>
                  {t('warehouse.loading.pending.title', { count: proposed.length })}
                </AlertTitle>
                <AlertDescription>
                  {t('warehouse.loading.pending.description', { time: formatTime(day.confirmBy) })}
                </AlertDescription>
              </Alert>
            )
          ) : null}

          {bookings.length === 0 ? (
            <Section>
              <EmptyState
                icon={Truck}
                title={t('warehouse.loading.empty.title')}
                description={t('warehouse.loading.empty.description')}
              />
            </Section>
          ) : (
            <>
              <Section
                title={t('warehouse.loading.timeline.title')}
                description={t('warehouse.loading.timeline.caption')}
              >
                <DockTimeline
                  docks={day.docks}
                  slots={timelineSlots}
                  now={now}
                  onSlotClick={slot => {
                    if (bookings.find(b => b.id === slot.id)?.tripNo) openSlot(slot.id);
                  }}
                />
              </Section>
              <Section title={t('warehouse.loading.slots.title')}>
                <DataTable<DockBooking>
                  label={t('warehouse.loading.slots.title')}
                  columns={columns}
                  data={trips}
                  getRowId={b => b.id}
                  onRowClick={b => openSlot(b.id)}
                  empty={
                    <EmptyState
                      size='inline'
                      icon={CalendarCheck}
                      title={t('warehouse.loading.empty.title')}
                    />
                  }
                />
              </Section>
            </>
          )}
        </>
      )}

      <RescheduleSlotDialog
        slots={movable}
        initialSlotId={rescheduleId}
        docks={day?.docks ?? []}
        open={rescheduleDialog.open}
        onOpenChange={rescheduleDialog.onOpenChange}
      />
    </div>
  );
}
