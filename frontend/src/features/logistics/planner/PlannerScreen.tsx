import { Boxes, Package, Route as RouteIcon, SlidersHorizontal, Truck } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import {
  isRunInProgress,
  usePlanningFleetQuery,
  usePlanningPoolQuery,
  usePlanningRunsQuery,
  type PlanVehicleType,
} from '@/api/logistics';
import { KpiCard } from '@/components/data/KpiCard';
import { useUrlDialog } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { PartnerSetupChecklist } from '@/features/transport/SetupChecklist';
import { formatDelta, formatNumber, formatTime } from '@/lib/format';
import { DashboardPage } from '@/patterns';


import { useLogisticsFormat } from '../shared/format';

import { PoolDateButton } from './PoolDateButton';
import { PoolSection } from './PoolSection';
import { RunHistorySection } from './RunHistorySection';
import { RunParamsDialog } from './RunParamsDialog';
import { useStartRun } from './useStartRun';

const TYPES: PlanVehicleType[] = ['SEMI', 'TRUCK', 'VAN'];

export interface PlannerScreenProps {
  date: string;
  onDateChange: (date: string) => void;
}

/** SCR-402 Planowanie tras (/logistics/planner): pool D+1, available fleet, run history, ad-hoc run (82, 84). */
export function PlannerScreen({ date, onDateChange }: PlannerScreenProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const pool = usePlanningPoolQuery(date);
  const runs = usePlanningRunsQuery();
  const fleet = usePlanningFleetQuery(date);
  const paramsDialog = useUrlDialog('DLG-401');
  const { start, pending, blocked, blockedUntil } = useStartRun();

  const shipments = pool.data ?? [];
  const warehouses = new Set(shipments.map(s => s.sender)).size;
  const pallets = shipments.reduce((sum, s) => sum + s.hu, 0);
  const ldm = shipments.reduce((sum, s) => sum + s.ldm, 0);
  const freeVehicles = fleet.data?.vehicles.filter(v => !v.busyTripId) ?? [];
  const byType = TYPES.map(
    type => `${freeVehicles.filter(v => v.type === type).length} ${type}`
  ).join(' · ');
  const lastRun = runs.data?.find(r => !isRunInProgress(r.status) && r.status !== 'FAILED');
  const lastRunCost = lastRun ? lastRun.trips.reduce((sum, trip) => sum + trip.cost, 0) : 0;
  const saving =
    lastRun && lastRun.soloCost > 0
      ? ((lastRunCost - lastRun.soloCost) / lastRun.soloCost) * 100
      : null;
  const dateLabel = fmt.planDate(date);
  const poolEmpty = !pool.isLoading && !pool.isError && shipments.length === 0;

  return (
    <>
      <DashboardPage
        header={{
          title: t('logistics.planner.title'),
          count: pool.isLoading || pool.isError ? undefined : formatNumber(shipments.length),
          subtitle: (
            <>
              {t('logistics.planner.subtitlePrefix')}{' '}
              <PoolDateButton date={date} onChange={onDateChange} />{' '}
              {t('logistics.planner.subtitleSuffix')}
            </>
          ),
          actions: (
            <>
              <Button variant='outline' onClick={paramsDialog.openDialog}>
                <SlidersHorizontal aria-hidden />
                {t('logistics.planner.params')}
              </Button>
              {blocked && blockedUntil ? (
                <span role='status' data-testid='run-too-soon-hint' className='type-caption self-center text-muted-foreground'>
                  {t('logistics.planner.tooSoonHint', { time: formatTime(blockedUntil) })}
                </span>
              ) : null}
              <Button onClick={() => void start(date)} loading={pending} disabled={poolEmpty || blocked}>
                <RouteIcon aria-hidden />
                {t('logistics.planner.run')}
              </Button>
            </>
          ),
        }}
        kpiLabel={t('logistics.planner.kpi.label')}
        kpis={
          <>
            <KpiCard
              label={t('logistics.planner.kpi.shipments')}
              icon={Package}
              loading={pool.isLoading}
              error={pool.isError}
              onRetry={() => void pool.refetch()}
              value={formatNumber(shipments.length)}
              comparison={t('logistics.planner.kpi.warehouses', { count: warehouses })}
            />
            <KpiCard
              label={t('logistics.planner.kpi.pallets')}
              icon={Boxes}
              loading={pool.isLoading}
              error={pool.isError}
              value={formatNumber(pallets)}
              comparison={t('logistics.planner.kpi.ldm', {
                value: formatNumber(ldm, { maximumFractionDigits: 1 }),
              })}
            />
            <KpiCard
              label={t('logistics.planner.kpi.vehicles')}
              icon={Truck}
              loading={fleet.isLoading}
              error={fleet.isError}
              value={formatNumber(freeVehicles.length)}
              comparison={byType}
            />
            <KpiCard
              label={t('logistics.planner.kpi.lastRun')}
              icon={RouteIcon}
              loading={runs.isLoading}
              error={runs.isError}
              value={lastRun ? fmt.runTime(lastRun.createdAt) : null}
              noDataText={t('logistics.planner.kpi.noRun')}
              delta={
                saving !== null
                  ? {
                      value: formatDelta(saving, { maximumFractionDigits: 0 }),
                      direction: 'down',
                      positive: true,
                    }
                  : undefined
              }
              comparison={saving !== null ? t('logistics.planner.kpi.vsSolo') : undefined}
            />
          </>
        }
      >
        <PartnerSetupChecklist />
        <PoolSection
          shipments={shipments}
          loading={pool.isLoading}
          error={pool.isError}
          onRetry={() => void pool.refetch()}
          dateLabel={dateLabel}
        />
        <RunHistorySection
          runs={runs.data ?? []}
          loading={runs.isLoading}
          error={runs.isError}
          onRetry={() => void runs.refetch()}
        />
      </DashboardPage>
      <RunParamsDialog
        open={paramsDialog.open}
        onOpenChange={paramsDialog.onOpenChange}
        date={date}
        dateLabel={dateLabel}
        onRun={() => start(date)}
      />
    </>
  );
}
