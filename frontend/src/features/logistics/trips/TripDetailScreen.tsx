import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  Ban,
  CircleCheck,
  CircleX,
  Clock,
  FileText,
  Info,
  MapPin,
  Route as RouteIcon,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { useCancelTripMutation, useKursQuery, type Trip, type TripStop } from '@/api/logistics';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { MapPanel } from '@/components/domain/logistics';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { ConfirmDialog, toast } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatDelta } from '@/lib/format';
import { DetailPage } from '@/patterns';

import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { CrewHos } from '../shared/CrewHos';
import { useLogisticsFormat } from '../shared/format';

import { TripPodCard } from './TripPodCard';

const col = createColumnHelper<TripStop>();

const inWindow = (s: TripStop) => s.actual !== null && s.actual <= s.windowTo;

/** SCR-406 Kurs — szczegóły (/logistics/routes/$routeId): stops with actual time, PoD per delivery, map (82). */
export function TripDetailScreen({ tripId }: { tripId: string }) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = useKursQuery(tripId);
  const cancel = useCancelTripMutation();
  const [cancelOpen, setCancelOpen] = React.useState(false);
  const [podSeq, setPodSeq] = React.useState<number | null>(null);
  const trip = query.data;

  const columns = React.useMemo(
    () => [
      col.accessor('seq', {
        enableSorting: false,
        header: t('logistics.kurs.stops.col.seq'),
        meta: { width: '40px', mobile: 'hidden' },
      }),
      col.display({
        id: 'stop',
        enableSorting: false,
        header: t('logistics.kurs.stops.col.stop'),
        meta: { label: t('logistics.kurs.stops.col.stop'), mobile: 'title' },
        cell: c => (
          <TextCell
            title={`${fmt.stopName(c.row.original)} · ${c.row.original.place ?? ''}`}
            className='max-w-40'
          >
            {fmt.stopName(c.row.original)}
          </TextCell>
        ),
      }),
      col.display({
        id: 'window',
        enableSorting: false,
        header: t('logistics.kurs.stops.col.window'),
        meta: { label: t('logistics.kurs.stops.col.window'), width: '112px' },
        cell: c => <TextCell>{fmt.window(c.row.original)}</TextCell>,
      }),
      col.accessor('actual', {
        enableSorting: false,
        header: t('logistics.kurs.stops.col.actual'),
        meta: { width: '92px' },
        cell: c => <TextCell>{c.getValue() ?? '—'}</TextCell>,
      }),
      col.accessor('status', {
        enableSorting: false,
        header: t('logistics.kurs.stops.col.status'),
        meta: { type: 'status', width: '120px', mobile: 'trailing' },
        cell: c => (
          <StatusCell>
            <StatusChip machine='tripStop' status={c.getValue()} />
          </StatusCell>
        ),
      }),
      col.display({
        id: 'actions',
        meta: { type: 'actions', width: '56px', label: t('logistics.common.rowActions') },
        enableHiding: false,
        cell: c => (
          <ActionsCell
            actions={[
              {
                label: t('logistics.kurs.showPod'),
                icon: FileText,
                disabled: !c.row.original.pod,
                onSelect: () => setPodSeq(c.row.original.seq),
              },
            ]}
          />
        ),
      }),
    ],
    [t, fmt]
  );

  const backLink = <BackLink to={lp('/routes')}>{partner ? t('transport.nav.routes') : t('logistics.kurs.back')}</BackLink>;

  if (query.isLoading || query.isError || !trip) {
    return (
      <DetailPage
        header={{ eyebrow: backLink, title: t('logistics.kurs.title', { id: tripId }) }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : {
                  type: 'notFound',
                  title: t('logistics.kurs.notFoundTitle'),
                  description: t('logistics.kurs.notFoundBody', { id: tripId }),
                  onBack: () => void navigate({ to: lp('/routes') }),
                }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const done = trip.stops.filter(s => s.status !== 'PENDING');
  const deliveries = trip.stops.filter(s => s.kind === 'DELIVERY');
  const withPod = deliveries.filter(s => s.pod);
  const onTime = done.filter(inWindow).length;
  const failed = trip.stops.find(s => s.status === 'DELIVERY_FAILED');
  const next = trip.stops.find(s => s.status === 'PENDING');
  const podStop =
    trip.stops.find(s => s.seq === podSeq && s.pod) ??
    // Fixture demo highlights the Bracia Nowak drop-off; live data has no preferred stop.
    (fixturesEnabled() ? [...withPod].reverse().find(s => s.company === 'Hurtownia Bracia Nowak') : undefined) ??
    withPod[withPod.length - 1];
  const cancellable = trip.status === 'DRAFT' || trip.status === 'APPROVED';
  const target = next ?? trip.stops[trip.stops.length - 1]!;

  const banner = tripBanner(trip, failed, done.length, t);
  const kmDelta = trip.actualKm !== null ? trip.actualKm - trip.plannedKm : null;
  const timeDelta =
    trip.actualDurationMin !== null ? trip.actualDurationMin - trip.plannedDurationMin : null;

  const confirmCancel = async () => {
    await cancel.mutateAsync({ tripId: trip.id });
    toast.success(t('logistics.kurs.cancelToast', { id: trip.id }));
  };

  return (
    <>
      <DetailPage
        header={{
          eyebrow: backLink,
          title: t('logistics.kurs.title', { id: trip.id }),
          status: <StatusChip machine='trip' status={trip.status} size='md' />,
          meta: [
            `${fmt.planDate(trip.date).split(',')[0]}, ${fmt.shortDate(trip.date)}`,
            trip.plate,
            `${trip.vehicleDescription} (${t(`logistics.common.vehicleType.${trip.vehicleType}`)})`,
            trip.driver ?? t('logistics.kursy.noDriver'),
            ...(trip.driverInactive ? [t('transport.trips.driverInactive')] : []),
          ].join(' · '),
          actions: (
            <>
              <Link
                to={lp('/documents')}
                search={{ trip: trip.id }}
                className={buttonVariants({ variant: 'outline' })}
              >
                <FileText aria-hidden />
                {t('logistics.kurs.documents')}
              </Link>
              {cancellable ? (
                <Button variant='ghost' onClick={() => setCancelOpen(true)}>
                  <Ban aria-hidden />
                  {t('logistics.kurs.cancel')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={
          <>
            {banner}
            <KpiGrid label={t('logistics.kurs.kpi.label')}>
              <KpiCard
                label={t('logistics.kurs.kpi.stops')}
                icon={MapPin}
                value={t('logistics.kurs.kpi.stopsValue', {
                  done: done.length,
                  total: trip.stops.length,
                })}
                comparison={
                  withPod.length === deliveries.length && deliveries.length > 0
                    ? t('logistics.kurs.kpi.allPod')
                    : t('logistics.kurs.kpi.podCount', { count: withPod.length })
                }
              />
              <KpiCard
                label={t('logistics.kurs.kpi.distance')}
                icon={RouteIcon}
                value={fmt.km(trip.actualKm ?? trip.plannedKm)}
                delta={
                  kmDelta !== null
                    ? {
                        value: `${kmDelta >= 0 ? '+' : '−'}${fmt.km(Math.abs(kmDelta))}`,
                        direction: kmDelta > 0 ? 'down' : 'up',
                        positive: kmDelta <= 0,
                      }
                    : undefined
                }
                comparison={
                  kmDelta !== null
                    ? t('logistics.kurs.kpi.vsPlan', { value: fmt.km(trip.plannedKm) })
                    : t('logistics.kurs.kpi.planned', { value: fmt.km(trip.plannedKm) })
                }
              />
              <KpiCard
                label={t('logistics.kurs.kpi.time')}
                icon={Clock}
                value={fmt.duration(trip.actualDurationMin ?? trip.plannedDurationMin)}
                delta={
                  timeDelta !== null
                    ? {
                        value: `${timeDelta >= 0 ? '+' : '−'}${Math.abs(timeDelta)} min`,
                        direction: timeDelta > 0 ? 'down' : 'up',
                        positive: timeDelta <= 0,
                      }
                    : undefined
                }
                comparison={
                  timeDelta !== null
                    ? t('logistics.kurs.kpi.vsPlanShort')
                    : t('logistics.kurs.kpi.planned', {
                        value: fmt.duration(trip.plannedDurationMin),
                      })
                }
              />
              <KpiCard
                label={t('logistics.kurs.kpi.onTime')}
                icon={CircleCheck}
                value={
                  done.length
                    ? formatDelta((onTime / done.length) * 100, {
                        maximumFractionDigits: 0,
                      }).replace(/^\+/, '')
                    : null
                }
                comparison={t('logistics.kurs.kpi.onTimeValue', {
                  count: onTime,
                  total: done.length || trip.stops.length,
                })}
              />
            </KpiGrid>
            <CrewHos crewMode={trip.crewMode} restMinutes={trip.restMinutes} crewExtraCost={trip.crewExtraCost} />
          </>
        }
        layoutClassName='lg:grid-cols-1 xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]'
        aside={
          <>
            <MapPanel
              mode='single'
              height={300}
              label={t('logistics.kurs.mapLabel', { id: trip.id })}
              delivery={{
                path: [
                  ...(trip.position ? [trip.position] : []),
                  { lat: target.lat, lng: target.lng },
                ],
                vehicle: trip.position ? { ...trip.position, name: trip.plate } : undefined,
                destination: {
                  lat: target.lat,
                  lng: target.lng,
                  name: target.company,
                  eta: target.actual ?? target.eta,
                  detail: t('logistics.kurs.etaDetail', { window: fmt.window(target) }),
                },
              }}
            />
            <TripPodCard stop={podStop ?? null} />
          </>
        }
      >
        <Section title={t('logistics.kurs.stops.title')} contentClassName='pt-3'>
          <DataTable
            label={t('logistics.kurs.stops.label', { id: trip.id })}
            columns={columns}
            data={trip.stops}
            getRowId={s => String(s.seq)}
            onRowClick={s => s.pod && setPodSeq(s.seq)}
          />
        </Section>
      </DetailPage>
      <ConfirmDialog
        open={cancelOpen}
        onOpenChange={setCancelOpen}
        type='destructive'
        title={t('logistics.kurs.cancelTitle', { id: trip.id })}
        description={t('logistics.kurs.cancelBody')}
        cancelLabel={t('logistics.kurs.keep')}
        confirmLabel={t('logistics.kurs.cancel')}
        onConfirm={confirmCancel}
      />
    </>
  );
}

function tripBanner(
  trip: Trip,
  failed: TripStop | undefined,
  done: number,
  t: (key: string, opts?: Record<string, unknown>) => string
) {
  if (failed)
    return (
      <Alert tone='danger' layout='banner'>
        <TriangleAlert aria-hidden />
        <AlertTitle>{t('logistics.kurs.banner.failedTitle', { seq: failed.seq })}</AlertTitle>
        <AlertDescription>
          {t('logistics.kurs.banner.failedBody', {
            company: failed.company,
            reason: failed.failureReason ?? '',
          })}
        </AlertDescription>
      </Alert>
    );
  if (trip.status === 'IN_PROGRESS')
    return (
      <Alert tone='info' layout='banner'>
        <Info aria-hidden />
        <AlertTitle>{t('logistics.kurs.banner.inProgressTitle')}</AlertTitle>
        <AlertDescription>
          {t('logistics.kurs.banner.inProgressBody', {
            id: trip.id,
            current: Math.min(done + 1, trip.stops.length),
            total: trip.stops.length,
          })}
        </AlertDescription>
      </Alert>
    );
  if (trip.status === 'COMPLETED')
    return (
      <Alert tone='success' layout='banner'>
        <CircleCheck aria-hidden />
        <AlertTitle>{t('logistics.kurs.banner.completedTitle')}</AlertTitle>
        <AlertDescription>{t('logistics.kurs.banner.completedBody')}</AlertDescription>
      </Alert>
    );
  if (trip.status === 'CANCELLED')
    return (
      <Alert tone='neutral' layout='banner'>
        <CircleX aria-hidden />
        <AlertTitle>{t('logistics.kurs.banner.cancelledTitle')}</AlertTitle>
        <AlertDescription>{t('logistics.kurs.banner.cancelledBody')}</AlertDescription>
      </Alert>
    );
  return null;
}
