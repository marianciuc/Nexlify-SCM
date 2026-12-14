import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Bell, CircleAlert, Eye, Inbox, TriangleAlert, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDockBoardQuery, useRemindDockSlotsMutation, type DockBoardSlot, type DockConfirmation } from '@/api/logistics';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DockTimeline } from '@/components/domain/warehouse';
import { EmptyState } from '@/components/feedback/EmptyState';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays';
import { getStatusMeta } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatDate, formatTime } from '@/lib/format';
import { DashboardPage, StateFrame } from '@/patterns';

import { useLogisticsPath } from '../shared/base';

const col = createColumnHelper<DockConfirmation>();
const range = (start: string, end: string) => `${formatTime(start)}–${formatTime(end)}`;

/**
 * SCR-413 Doki i sloty (/logistics/docks): D+1 slots per seller warehouse, confirmation status, unconfirmed until
 * 18:00 (82). Slot → details (84 SCR-413.01); "Przypomnij sprzedawcy" (SCR-413.02); X: 422 DOCK_SLOT_INFEASIBLE.
 */
export function DocksScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const query = useDockBoardQuery();
  const remind = useRemindDockSlotsMutation();
  const [selected, setSelected] = React.useState<DockBoardSlot | null>(null);
  const [infeasible, setInfeasible] = React.useState<string[]>([]);
  const board = query.data;

  const statusLabel = React.useCallback(
    (status: DockBoardSlot['status']) => {
      const meta = getStatusMeta('dockSlot', status);
      return meta ? t(meta.labelKey) : status;
    },
    [t]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('warehouse', {
        header: t('logistics.docks.col.warehouse'),
        meta: { mobile: 'title' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.accessor('dock', {
        header: t('logistics.docks.col.dock'),
        meta: { width: '90px' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      col.display({
        id: 'time',
        header: t('logistics.docks.col.time'),
        meta: { label: t('logistics.docks.col.time'), width: '120px', mobile: 'subtitle' },
        cell: c => <TextCell>{range(c.row.original.start, c.row.original.end)}</TextCell>,
      }),
      col.accessor('tripId', {
        header: t('logistics.docks.col.trip'),
        meta: { type: 'mono', width: '100px' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      col.accessor('status', {
        header: t('logistics.docks.col.status'),
        meta: { type: 'status', width: '210px', mobile: 'trailing' },
        cell: c => {
          const row = c.row.original;
          return (
            <StatusCell>
              {row.infeasible ? (
                <StatusChip tone='danger' icon={TriangleAlert} label={t('logistics.opsStatus.dock.infeasible')} />
              ) : row.status === 'PROPOSED' ? (
                <span className='flex flex-col items-start gap-0.5'>
                  <StatusChip
                    machine='dockSlot'
                    status='PROPOSED'
                    label={t('logistics.opsStatus.dock.waiting', { time: board?.deadline ?? '18:00' })}
                  />
                  {row.remindedAt ? (
                    <span className='type-caption text-muted-foreground'>
                      {t('logistics.docks.remindedAt', { time: formatTime(row.remindedAt) })}
                    </span>
                  ) : null}
                </span>
              ) : (
                <StatusChip machine='dockSlot' status={row.status} />
              )}
            </StatusCell>
          );
        },
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              {
                label: t('logistics.docks.openTrip'),
                icon: Eye,
                onSelect: () =>
                  void navigate({ to: lp('/routes/$routeId'), params: { routeId: c.row.original.tripId } }),
              },
            ]}
          />
        ),
      }),
    ],
    [t, navigate, lp, board?.deadline]
  );

  const sendReminder = async () => {
    try {
      const result = await remind.mutateAsync();
      setInfeasible(result.infeasible);
      if (result.sent > 0)
        toast.success(t('logistics.docks.reminded'), {
          description: t('logistics.docks.remindedBody', { count: result.sent }),
        });
      else if (result.infeasible.length === 0) toast.info(t('logistics.docks.nothingToRemind'));
    } catch {
      toast.error(t('dialog.operationError'), { onRetry: () => void sendReminder() });
    }
  };

  const dateLabel = board ? formatDate(`${board.date}T12:00:00`) : '';

  return (
    <DashboardPage
      header={{
        title: t('logistics.docks.title'),
        subtitle: board
          ? t('logistics.docks.subtitle', { date: dateLabel, time: board.deadline })
          : undefined,
        actions: (
          <Button variant='outline' onClick={() => void sendReminder()} loading={remind.isPending} disabled={!board}>
            <Bell aria-hidden />
            {t('logistics.docks.remind')}
          </Button>
        ),
      }}
      above={
        infeasible.length > 0 ? (
          <Alert tone='danger' layout='banner'>
            <CircleAlert aria-hidden />
            <AlertTitle>{t('logistics.docks.infeasibleTitle')}</AlertTitle>
            <AlertDescription>{t('logistics.docks.infeasibleBody', { trips: infeasible.join(', ') })}</AlertDescription>
          </Alert>
        ) : undefined
      }
    >
      {query.isLoading ? (
        <StateFrame type='loading' loadingPreset='card' loadingCount={2} />
      ) : query.isError || !board ? (
        <StateFrame type='error' onRetry={() => void query.refetch()} />
      ) : (
        <>
          <section aria-label={t('logistics.docks.timelineLabel', { date: dateLabel })} className='min-w-0'>
            <DockTimeline
              docks={board.docks.map(d => ({ id: d, label: d }))}
              slots={board.slots.map(s => ({
                id: s.id,
                dockId: s.dock,
                start: s.start,
                end: s.end,
                label: s.ref ? `${s.ref} · ${statusLabel(s.status)}` : statusLabel(s.status),
                tone: getStatusMeta('dockSlot', s.status)?.tone ?? 'neutral',
              }))}
              now={new Date()}
              onSlotClick={slot => setSelected(board.slots.find(s => s.id === slot.id) ?? null)}
            />
          </section>
          {selected ? (
            <Section
              title={selected.ref ? t('logistics.docks.selected', { ref: selected.ref }) : t('logistics.docks.slotFree')}
              actions={
                <Button variant='ghost' size='icon' aria-label={t('logistics.docks.close')} onClick={() => setSelected(null)}>
                  <X aria-hidden />
                </Button>
              }
            >
              <KeyValueList
                items={[
                  { id: 'dock', label: t('logistics.docks.dock'), value: selected.dock },
                  { id: 'time', label: t('logistics.docks.time'), value: range(selected.start, selected.end) },
                  {
                    id: 'status',
                    label: t('logistics.docks.status'),
                    value: <StatusChip machine='dockSlot' status={selected.status} />,
                  },
                ]}
              />
            </Section>
          ) : null}
          <DataTable
            label={t('logistics.docks.label')}
            columns={columns}
            data={board.confirmations}
            getRowId={c => c.id}
            empty={<EmptyState size='inline' icon={Inbox} title={t('logistics.docks.empty')} />}
          />
        </>
      )}
    </DashboardPage>
  );
}
