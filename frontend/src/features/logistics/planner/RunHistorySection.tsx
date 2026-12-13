import { Link } from '@tanstack/react-router';
import { History, Route as RouteIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isRunInProgress, type PlanningRun } from '@/api/logistics';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';

import { useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';

export interface RunHistorySectionProps {
  runs: PlanningRun[];
  loading: boolean;
  error: boolean;
  onRetry: () => void;
}

/** SCR-402 "Historia przebiegów" — each row opens SCR-403 (84 SCR-402.05). */
export function RunHistorySection({ runs, loading, error, onRetry }: RunHistorySectionProps) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const fmt = useLogisticsFormat();

  const details = (run: PlanningRun) => {
    if (isRunInProgress(run.status))
      return t('logistics.planner.history.progress', { progress: run.progress ?? 0 });
    const parts: string[] = [];
    if (run.trigger === 'MANUAL') parts.push(t('logistics.planner.history.manual'));
    if (run.requestedByEmail) parts.push(t('transport.runs.requestedBy', { email: run.requestedByEmail }));
    if (run.decidedByEmail) parts.push(t('transport.runs.decidedBy', { email: run.decidedByEmail }));
    if (run.status === 'APPROVED' || run.status === 'PROPOSED') {
      parts.push(
        t('logistics.common.trips', { count: run.trips.length }),
        t('logistics.common.shipments', { count: run.shipmentsCount })
      );
    }
    if (run.status === 'FAILED' && run.error) parts.push(run.error);
    return parts.join(' · ');
  };

  let content: React.ReactNode;
  if (loading) content = <LoadingState preset='row' count={3} />;
  else if (error) content = <ErrorState type='error' size='inline' onRetry={onRetry} />;
  else if (runs.length === 0)
    content = (
      <EmptyState size='inline' icon={History} title={t('logistics.planner.history.empty')} />
    );
  else
    content = (
      <ul aria-label={t('logistics.planner.history.label')} className='flex flex-col'>
        {runs.map(run => {
          const meta = details(run);
          return (
            <li key={run.id} className='border-b border-border last:border-b-0'>
              <Link
                to={lp('/planner/runs/$runId')}
                params={{ runId: run.id }}
                aria-label={t('logistics.planner.history.open', { number: run.number })}
                className='-mx-2 flex items-center gap-3 rounded-md px-2 py-3 outline-none hover:bg-muted/60 focus-visible:ring-2 focus-visible:ring-ring'
              >
                <span
                  aria-hidden
                  className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'
                >
                  <RouteIcon className='size-4' />
                </span>
                <span className='flex min-w-0 flex-1 flex-col gap-0.5'>
                  <span className='type-body-strong text-foreground'>
                    {t('logistics.common.runNumber', { number: run.number })}
                  </span>
                  <span className='type-caption truncate text-muted-foreground'>
                    {meta
                      ? t('logistics.planner.history.meta', {
                          time: fmt.runTime(run.createdAt),
                          details: meta,
                        })
                      : fmt.runTime(run.createdAt)}
                  </span>
                </span>
                <StatusChip machine='planningRun' status={run.status} />
              </Link>
            </li>
          );
        })}
      </ul>
    );

  return (
    <Section title={t('logistics.planner.history.title')} contentClassName='pt-2'>
      {content}
    </Section>
  );
}
