import { useTranslation } from 'react-i18next';

import { useForecastRuns } from '@/api/analytics/forecast';
import type { RunView } from '@/api/analytics/forecast-types';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatNumber } from '@/lib/format';

/** "automatycznie" for the nightly job, "przez anna@firma.pl" for a person (a run without an e-mail counts as automatic). */
export function runAuthor(t: (key: string, options?: Record<string, unknown>) => string, run: Pick<RunView, 'trigger' | 'requestedByEmail'>): string {
  return run.trigger !== 'NIGHTLY' && run.requestedByEmail ? t('analysis.replenishment.run.by', { email: run.requestedByEmail }) : t('analysis.replenishment.run.automatic');
}

/** "Historia przeliczeń": the last 20 runs of the company, newest first (side panel). */
export function RunHistoryPanel({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const query = useForecastRuns({ enabled: open });
  const runs = query.data ?? [];
  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      width={480}
      title={t('analysis.replenishment.runs.title')}
      description={t('analysis.replenishment.runs.description')}
      footer={
        <Button variant='outline' onClick={() => onOpenChange(false)}>
          {t('analysis.replenishment.close')}
        </Button>
      }
    >
      {query.isLoading ? (
        <LoadingState preset='card' count={3} />
      ) : query.isError ? (
        <ErrorState onRetry={() => void query.refetch()} />
      ) : runs.length === 0 ? (
        <EmptyState size='inline' title={t('analysis.replenishment.runs.empty')} />
      ) : (
        <ol className='flex flex-col divide-y divide-border' aria-label={t('analysis.replenishment.runs.title')}>
          {runs.map((run) => (
            <li key={run.id} className='flex flex-col gap-1 py-3' data-testid='run-row'>
              <div className='flex items-center justify-between gap-2'>
                <span className='type-body-strong'>{formatDateTime(run.finishedAt ?? run.startedAt)}</span>
                {run.status === 'OK' ? (
                  <StatusChip tone='success' label={t('analysis.replenishment.runs.status.OK')} />
                ) : run.status === 'FAILED' ? (
                  <StatusChip tone='danger' label={t('analysis.replenishment.runs.status.FAILED')} />
                ) : (
                  <StatusChip tone='progress' label={t('analysis.replenishment.runs.status.RUNNING')} />
                )}
              </div>
              <span className='type-caption text-muted-foreground'>
                {t(`analysis.replenishment.run.trigger.${run.trigger}`)} · {runAuthor(t, run)}
              </span>
              <span className='type-caption text-muted-foreground'>{t('analysis.replenishment.runs.products', { count: run.products, formatted: formatNumber(run.products) })}</span>
              {run.status === 'FAILED' ? <span className='type-caption text-status-danger-fg'>{t('analysis.replenishment.runs.failedHint')}</span> : null}
            </li>
          ))}
        </ol>
      )}
    </DetailSheet>
  );
}
