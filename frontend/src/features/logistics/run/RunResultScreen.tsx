import { Link, useNavigate } from '@tanstack/react-router';
import {
  ArrowLeft,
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

import { isRunInProgress, usePlanningRunQuery } from '@/api/logistics';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { MapPanel } from '@/components/domain/logistics';
import { useUrlDialog } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDelta, formatQuantity } from '@/lib/format';
import { DetailPage, StateFrame } from '@/patterns';

import { useStartRun } from '../planner/useStartRun';
import { tripsToMapRoutes, useLogisticsFormat } from '../shared/format';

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
  const fmt = useLogisticsFormat();
  const navigate = useNavigate();
  const query = usePlanningRunQuery(runId);
  const approve = useUrlDialog('DLG-403');
  const reject = useUrlDialog('DLG-402');
  const { start, pending } = useStartRun();
  const [focusedTrip, setFocusedTrip] = React.useState<string | null>(null);
  const run = query.data;
  const routes = React.useMemo(() => tripsToMapRoutes(run?.trips ?? []), [run?.trips]);

  const backLink = (
    <Link
      to='/logistics/planner'
      className='type-body-strong inline-flex w-fit items-center gap-1.5 rounded-sm text-primary outline-none hover:underline focus-visible:ring-2 focus-visible:ring-ring'
    >
      <ArrowLeft aria-hidden className='size-4' />
      {t('logistics.run.back')}
    </Link>
  );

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
                  onBack: () => void navigate({ to: '/logistics/planner' }),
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
  const meta = running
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
            label={t('logistics.run.kpi.km')}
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
            highlightedRouteId={focusedTrip}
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
