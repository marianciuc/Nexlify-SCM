import { createColumnHelper } from '@tanstack/react-table';
import { ArrowDown, ArrowUp, ArrowUpDown, CircleAlert, UserRound } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  ConstraintViolationError,
  useReorderStopMutation,
  type ConstraintViolation,
  type PlanningRun,
  type PlanStop,
} from '@/api/logistics';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { LoadBar, TruckLoadPlan } from '@/components/domain/logistics';
import { Section } from '@/components/layout/Section';
import { ConfirmDialog, DetailSheet, toast, useUrlDialog } from '@/components/overlays';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatMoney, formatPercent } from '@/lib/format';

import { CrewHos } from '../shared/CrewHos';
import { useLogisticsFormat } from '../shared/format';

import { AssignDriverDialog } from './AssignDriverDialog';

const stopCol = createColumnHelper<PlanStop>();
const costCol = createColumnHelper<{ order: string; share: number; cost: number }>();

export interface TripDrawerProps {
  run: PlanningRun;
  tripId: string | null;
  onClose: () => void;
}

/**
 * DRW-401 Rejs — szczegóły (Sheet 880): stops with windows/ETA, LIFO load plan (TruckLoadPlan + LoadBar),
 * cost split by order (∝ C_solo). Footer: manual reorder (→ DLG-404 on 422) and DLG-405 assignment.
 */
export function TripDrawer({ run, tripId, onClose }: TripDrawerProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const trip = run.trips.find(x => x.id === tripId) ?? null;
  const assign = useUrlDialog('DLG-405');
  const reorder = useReorderStopMutation();
  const [reordering, setReordering] = React.useState(false);
  const [violation, setViolation] = React.useState<ConstraintViolation | null>(null);
  const [violationOpen, setViolationOpen] = React.useState(false);
  const [showReason, setShowReason] = React.useState(false);
  const undoRef = React.useRef(false);
  const editable = run.status === 'PROPOSED';

  React.useEffect(() => {
    setReordering(false);
    setShowReason(false);
    setViolation(null);
  }, [tripId]);

  const move = React.useCallback(
    async (index: number, direction: 'up' | 'down') => {
      if (!trip) return;
      setShowReason(false);
      try {
        await reorder.mutateAsync({ runId: run.id, tripId: trip.id, index, direction });
        toast.success(t('logistics.drawer.reordered'));
      } catch (e) {
        if (e instanceof ConstraintViolationError) {
          setViolation(e.violation);
          undoRef.current = false;
          setViolationOpen(true);
        } else toast.error(t('dialog.operationError'));
      }
    },
    [reorder, run.id, trip, t]
  );

  const stopColumns = React.useMemo(() => {
    const base = [
      stopCol.accessor('seq', {
        enableSorting: false,
        header: t('logistics.drawer.col.seq'),
        meta: { width: '48px', mobile: 'hidden' },
      }),
      stopCol.display({
        id: 'stop',
        enableSorting: false,
        header: t('logistics.drawer.col.stop'),
        meta: { label: t('logistics.drawer.col.stop'), mobile: 'title' },
        cell: c => <TextCell title={c.row.original.place}>{fmt.stopName(c.row.original)}</TextCell>,
      }),
      stopCol.display({
        id: 'window',
        enableSorting: false,
        header: t('logistics.drawer.col.window'),
        meta: { label: t('logistics.drawer.col.window'), width: '120px' },
        cell: c => <TextCell>{fmt.window(c.row.original)}</TextCell>,
      }),
      stopCol.accessor('eta', {
        enableSorting: false,
        header: t('logistics.drawer.col.eta'),
        meta: { width: '70px' },
        cell: c => <TextCell>{c.getValue()}</TextCell>,
      }),
      stopCol.display({
        id: 'units',
        enableSorting: false,
        header: t('logistics.drawer.col.units'),
        meta: { label: t('logistics.drawer.col.units'), width: '150px' },
        cell: c => <TextCell>{fmt.stopUnits(c.row.original)}</TextCell>,
      }),
    ];
    if (!reordering) return base;
    return [
      ...base,
      stopCol.display({
        id: 'move',
        enableSorting: false,
        header: t('logistics.drawer.col.move'),
        meta: { label: t('logistics.drawer.col.move'), width: '96px', align: 'right' },
        cell: c => {
          const i = c.row.index;
          const last = (trip?.stops.length ?? 0) - 1;
          const name = c.row.original.company;
          return (
            <span className='flex justify-end gap-1'>
              <Button
                variant='ghost'
                size='icon-sm'
                disabled={i === 0 || reorder.isPending}
                aria-label={t('logistics.drawer.moveUp', { name })}
                onClick={() => void move(i, 'up')}
              >
                <ArrowUp aria-hidden />
              </Button>
              <Button
                variant='ghost'
                size='icon-sm'
                disabled={i === last || reorder.isPending}
                aria-label={t('logistics.drawer.moveDown', { name })}
                onClick={() => void move(i, 'down')}
              >
                <ArrowDown aria-hidden />
              </Button>
            </span>
          );
        },
      }),
    ];
  }, [t, fmt, reordering, trip?.stops.length, reorder.isPending, move]);

  const costColumns = React.useMemo(
    () => [
      costCol.accessor('order', {
        enableSorting: false,
        header: t('logistics.drawer.costCol.order'),
        meta: { type: 'mono', mobile: 'title' },
        cell: c => <MonoCell>{c.getValue()}</MonoCell>,
      }),
      costCol.accessor('share', {
        enableSorting: false,
        header: t('logistics.drawer.costCol.share'),
        meta: { type: 'number', width: '160px' },
        cell: c => <NumberCell>{formatPercent(c.getValue())}</NumberCell>,
      }),
      costCol.accessor('cost', {
        enableSorting: false,
        header: t('logistics.drawer.costCol.cost'),
        meta: { type: 'number', width: '140px', mobile: 'trailing' },
        cell: c => <NumberCell>{formatMoney(c.getValue())}</NumberCell>,
      }),
    ],
    [t]
  );

  if (!trip) {
    return (
      <DetailSheet
        open={tripId !== null}
        onOpenChange={open => !open && onClose()}
        title={tripId ?? ''}
        width={880}
      >
        <p className='type-body text-muted-foreground'>{t('logistics.drawer.notFound')}</p>
      </DetailSheet>
    );
  }

  const costRows = trip.costShares.map(s => ({
    ...s,
    cost: Math.round(s.share * trip.cost * 100) / 100,
  }));
  const vehicleCaption = `${t(`ops.truck.vehicle.${trip.vehicleType}`)} · ${t('logistics.drawer.lifoNote')}`;

  return (
    <>
      <DetailSheet
        open={tripId !== null}
        onOpenChange={open => !open && onClose()}
        width={880}
        title={t('logistics.drawer.title', {
          id: trip.id,
          plate: trip.plate,
          type: t(`logistics.common.vehicleType.${trip.vehicleType}`),
        })}
        description={t('logistics.drawer.description', {
          stops: t('logistics.common.stops', { count: trip.stops.length }),
          km: fmt.km(trip.km),
          duration: fmt.duration(trip.durationMin),
          cost: fmt.money(trip.cost),
        })}
        footer={
          <>
            {editable ? (
              <Button
                variant='outline'
                onClick={() => setReordering(v => !v)}
                aria-pressed={reordering}
              >
                <ArrowUpDown aria-hidden />
                {reordering ? t('logistics.drawer.reorderDone') : t('logistics.drawer.reorder')}
              </Button>
            ) : null}
            {run.status === 'PROPOSED' || run.status === 'APPROVED' ? (
              <Button onClick={assign.openDialog}>
                <UserRound aria-hidden />
                {t('logistics.drawer.assign')}
              </Button>
            ) : null}
          </>
        }
      >
        <div className='flex flex-col gap-4'>
          {showReason && violation ? (
            <Alert tone='danger'>
              <CircleAlert aria-hidden />
              <AlertTitle>{t('logistics.drawer.violationTitle')}</AlertTitle>
              <AlertDescription>
                {t('logistics.drawer.violationBody', {
                  position: violation.position,
                  minutes: violation.lateMin,
                })}
              </AlertDescription>
            </Alert>
          ) : null}
          <p className='type-body text-muted-foreground'>
            {t('logistics.drawer.driver')}:{' '}
            <span className='type-body-strong text-foreground'>
              {trip.driver ?? t('logistics.drawer.noDriver')}
            </span>
          </p>
          <CrewHos crewMode={trip.crewMode} restMinutes={trip.restMinutes} crewExtraCost={trip.crewExtraCost} />
          <DataTable
            label={t('logistics.drawer.stopsLabel', { id: trip.id })}
            columns={stopColumns}
            data={trip.stops}
            getRowId={s => `${s.seq}-${s.company}`}
          />
          <Section
            title={t('logistics.drawer.loadTitle')}
            contentClassName='flex flex-col gap-4 pt-3'
          >
            <TruckLoadPlan vehicle={trip.vehicleType} slots={trip.slots} caption={vehicleCaption} />
            <div className='flex max-w-md flex-col gap-3'>
              <LoadBar metric='weight' value={trip.weightKg} capacity={trip.weightCapacityKg} />
              <LoadBar metric='ldm' value={trip.ldm} capacity={trip.ldmCapacity} />
            </div>
          </Section>
          <Section title={t('logistics.drawer.costTitle')} contentClassName='pt-3'>
            <DataTable
              label={t('logistics.drawer.costLabel', { id: trip.id })}
              columns={costColumns}
              data={costRows}
              getRowId={r => r.order}
            />
          </Section>
        </div>
      </DetailSheet>
      <AssignDriverDialog
        run={run}
        trip={trip}
        open={assign.open}
        onOpenChange={assign.onOpenChange}
      />
      {violation ? (
        <ConfirmDialog
          open={violationOpen}
          onOpenChange={open => {
            setViolationOpen(open);
            if (!open && !undoRef.current) setShowReason(true);
          }}
          title={t('logistics.violation.title')}
          description={t('logistics.violation.body', {
            moved: violation.movedCompany,
            before: violation.beforeCompany,
            position: violation.position,
            eta: violation.eta,
            window: `${violation.windowFrom}–${violation.windowTo}`,
            minutes: violation.lateMin,
          })}
          cancelLabel={t('logistics.violation.showReason')}
          confirmLabel={t('logistics.violation.undo')}
          onConfirm={() => {
            undoRef.current = true;
            setShowReason(false);
          }}
        />
      ) : null}
    </>
  );
}
