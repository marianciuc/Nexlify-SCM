import { useNavigate } from '@tanstack/react-router';
import {
  Check,
  CircleX,
  Columns3,
  Leaf,
  Map as MapIcon,
  PackageX,
  Route as RouteIcon,
  Wallet,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isRunInProgress, usePlanningRunQuery, useRunGeometryQuery } from '@/api/logistics';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { MapPanel } from '@/components/domain/logistics';
import { BackLink } from '@/components/navigation/BackLink';
import { useUrlDialog } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDelta, formatQuantity } from '@/lib/format';
import { DetailPage, StateFrame } from '@/patterns';

import { useStartRun } from '../planner/useStartRun';
import { useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';
import { applyTripGeometry, straightFallbackRoads, tripsToMapRoutes } from '../shared/map-route';

import { ApprovePlanDialog } from './ApprovePlanDialog';
import { RejectPlanDialog } from './RejectPlanDialog';
import { RunProgress } from './RunProgress';
import { RunStatusBanner } from './RunStatusBanner';
import { RunTripsSection } from './RunTripsSection';
import { TripDrawer } from './TripDrawer';
import { UnassignedAlert } from './UnassignedAlert';

export interface RunResultScreenProps {
  runId: string;
  /** DRW-401 open for this trip (`?trip=`). */
  tripId: string | null;
  onTripChange: (tripId: string | null) => void;
  view: 'map' | 'table';
  onViewChange: (view: 'map' | 'table') => void;
}

/**
 * SCR-403 Wynik planowania (/logistics/planner/runs/$runId): map (route colour per trip) + trip list 60/40,
 * savings KPIs, unassigned shipments, approve / reject. Follows a running run through QUEUED → SOLVING.
 */
export function RunResultScreen({
  runId,
  tripId,
  onTripChange,
  view,
  onViewChange,
}: RunResultScreenProps) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = usePlanningRunQuery(runId);
  const runForGeometry = query.data;
  const geometry = useRunGeometryQuery(
    runId,
    !!runForGeometry && !isRunInProgress(runForGeometry.status) && runForGeometry.status !== 'FAILED'
  );
  const approve = useUrlDialog('DLG-403');
  const reject = useUrlDialog('DLG-402');
  const { start, pending } = useStartRun();
  const [focusedTrip, setFocusedTrip] = React.useState<string | null>(null);
  const run = query.data;
  const routes = React.useMemo(() => {
    const base = tripsToMapRoutes(run?.trips ?? []).map(route => ({
      ...route,
      detail: route.km === undefined ? undefined : fmt.km(route.km),
    }));
    if (geometry.isError) return base.map(straightFallbackRoads);
    return applyTripGeometry(base, geometry.data);
  }, [run?.trips, fmt, geometry.data, geometry.isError]);

  const backLink = <BackLink to={lp('/planner')}>{t('logistics.run.back')}</BackLink>;

  if (query.isLoading || query.isError || !run) {
    return (
      <DetailPage
        header={{ eyebrow: backLink, title: t('logistics.run.title', { number: runId }) }}
        state={
          query.isLoading
            ? { type: 'loading' }
            : query.isError
              ? { type: 'error', onRetry: () => void query.refetch() }
              : {
                  type: 'notFound',
                  title: t('logistics.run.notFoundTitle'),
                  description: t('logistics.run.notFoundBody', { id: runId }),
                  onBack: () => void navigate({ to: lp('/planner') }),
                }
        }
      >
        {null}
      </DetailPage>
    );
  }

  const running = isRunInProgress(run.status);
  const hasResult = !running && run.status !== 'FAILED' && run.trips.length > 0;
  const cost = run.trips.reduce((sum, trip) => sum + trip.cost, 0);
  const km = run.trips.reduce((sum, trip) => sum + trip.km, 0);
  const pct = (value: number, base: number) =>
    formatDelta(((value - base) / base) * 100, { maximumFractionDigits: 0 });
  const shipments = t('logistics.common.shipments', { count: run.shipmentsCount });
  const authors = [
    run.requestedByEmail ? t('transport.runs.requestedBy', { email: run.requestedByEmail }) : null,
    run.decidedByEmail ? t('transport.runs.decidedBy', { email: run.decidedByEmail }) : null,
  ].filter(Boolean);
  const baseMeta = running
    ? t('logistics.run.metaPending', {
        date: fmt.planDateTitle(run.date),
        shipments,
        created: fmt.runTime(run.createdAt),
      })
    : t('logistics.run.meta', {
        date: fmt.planDateTitle(run.date),
        shipments,
        trips: t('logistics.common.trips', { count: run.trips.length }),
        computed: run.computedAt ? fmt.runTime(run.computedAt) : '—',
      });
  const meta = [baseMeta, ...authors].join(' · ');

  const header = {
    eyebrow: backLink,
    title: t('logistics.run.title', { number: run.number }),
    status: <StatusChip machine='planningRun' status={run.status} size='md' />,
    meta,
    actions: hasResult ? (
      <>
        <Button
          variant='ghost'
          onClick={() => onViewChange(view === 'map' ? 'table' : 'map')}
          aria-pressed={view === 'table'}
        >
          {view === 'map' ? <Columns3 aria-hidden /> : <MapIcon aria-hidden />}
          {view === 'map' ? t('logistics.run.showTable') : t('logistics.run.showMap')}
        </Button>
        {run.status === 'PROPOSED' ? (
          <>
            <Button variant='outline' onClick={reject.openDialog}>
              <CircleX aria-hidden />
              {t('logistics.run.reject')}
            </Button>
            <Button onClick={approve.openDialog}>
              <Check aria-hidden />
              {t('logistics.run.approve')}
            </Button>
          </>
        ) : null}
      </>
    ) : null,
  };

  const above = (
    <>
      <RunStatusBanner run={run} onRetry={() => void start(run.date)} retrying={pending} />
      {running ? <RunProgress status={run.status} progress={run.progress ?? 0} /> : null}
      {run.status === 'FAILED' ? (
        <StateFrame
          type='empty'
          icon={RouteIcon}
          title={t('logistics.run.noResult')}
          description={t('logistics.run.noResultBody')}
        />
      ) : null}
      {hasResult ? (
        <KpiGrid label={t('logistics.run.kpi.label')}>
          <KpiCard
            label={t('logistics.run.kpi.cost')}
            icon={Wallet}
            value={fmt.money(cost)}
            delta={{ value: pct(cost, run.soloCost), direction: 'down', positive: true }}
            comparison={t('logistics.run.kpi.vsSolo', { amount: fmt.money(run.soloCost) })}
          />
          <KpiCard
            label={
              <span className='flex flex-col gap-0.5'>
                <span>{t('logistics.run.kpi.km')}</span>
                <span className='type-caption font-sans font-normal normal-case tracking-normal text-muted-foreground'>
                  {t('logistics.run.kpi.kmScope')}
                </span>
              </span>
            }
            icon={RouteIcon}
            value={fmt.km(km)}
            delta={{ value: pct(km, run.naiveKm), direction: 'down', positive: true }}
            comparison={t('logistics.run.kpi.vsNaive')}
          />
          <KpiCard
            label={t('logistics.run.kpi.co2')}
            icon={Leaf}
            value={formatQuantity(run.co2Kg, 'kg')}
            delta={{ value: pct(run.co2Kg, run.naiveCo2Kg), direction: 'down', positive: true }}
            comparison={t('logistics.run.kpi.estimate')}
          />
          <KpiCard
            label={t('logistics.run.kpi.unassigned')}
            icon={PackageX}
            value={String(run.unassigned.length)}
            comparison={run.unassigned[0]?.reason ?? t('logistics.run.kpi.allAssigned')}
          />
        </KpiGrid>
      ) : null}
    </>
  );

  return (
    <>
      <DetailPage
        header={header}
        above={above}
        layoutClassName='lg:grid-cols-1 lg:items-stretch xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]'
        aside={
          hasResult ? (
            <RunTripsSection
              trips={run.trips}
              focusedId={focusedTrip}
              selectedId={tripId}
              onFocus={setFocusedTrip}
              onOpen={onTripChange}
              view={view}
              onViewChange={onViewChange}
            />
          ) : undefined
        }
        below={hasResult ? <UnassignedAlert items={run.unassigned} /> : undefined}
      >
        {hasResult ? (
          <MapPanel
            mode='routes'
            routes={routes}
            highlightedRouteId={focusedTrip ?? tripId}
            onHighlightRoute={setFocusedTrip}
            selectedRouteId={tripId}
            view={view}
            onViewChange={onViewChange}
            height={420}
            label={t('logistics.run.mapLabel', { date: fmt.planDate(run.date) })}
            onRouteSelect={onTripChange}
          />
        ) : null}
      </DetailPage>
      <TripDrawer run={run} tripId={tripId} onClose={() => onTripChange(null)} />
      {run.status === 'PROPOSED' ? (
        <>
          <ApprovePlanDialog run={run} open={approve.open} onOpenChange={approve.onOpenChange} />
          <RejectPlanDialog run={run} open={reject.open} onOpenChange={reject.onOpenChange} />
        </>
      ) : null}
    </>
  );
}
