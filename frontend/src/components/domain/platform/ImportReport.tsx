import { CircleAlert, Download, FileSpreadsheet } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { StatusCode } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `ImportReport` (22:3370) `State`. */
export type ImportReportState = 'Running' | 'Done' | 'WithErrors' | 'Failed';

/** Import machine status (81 §3) per visual state; Running can also be APPLYING. */
const STATE_STATUS: Record<ImportReportState, StatusCode<'import'>> = {
  Running: 'VALIDATING',
  Done: 'COMPLETED',
  WithErrors: 'COMPLETED_WITH_ERRORS',
  Failed: 'FAILED',
};

/** Visual state from the import status. */
export function importReportState(status: StatusCode<'import'>): ImportReportState {
  switch (status) {
    case 'COMPLETED':
      return 'Done';
    case 'COMPLETED_WITH_ERRORS':
      return 'WithErrors';
    case 'FAILED':
    case 'REJECTED':
      return 'Failed';
    default:
      return 'Running';
  }
}

export interface ImportRowError {
  row: number;
  column: string;
  message: React.ReactNode;
}

export interface ImportReportProps extends Omit<React.ComponentProps<'section'>, 'children'> {
  state: ImportReportState;
  /** Exact backend status when it differs from the default for the state (e.g. `APPLYING`, `REJECTED`). */
  status?: StatusCode<'import'>;
  fileName: string;
  /** Rows in the file; `null` → "—" (file could not be parsed). */
  totalRows: number | null;
  savedRows: number;
  errorCount: number;
  /** Running: progress 0–100. */
  progress?: number;
  /** WithErrors: first error rows (full list in the CSV report). */
  errors?: ReadonlyArray<ImportRowError>;
  /** Failed: reason (`Plik nie jest w formacie UTF-8 CSV. Użyj szablonu.`). */
  failureMessage?: React.ReactNode;
  onDownloadErrors?: () => void;
}

/** Import report (SCR-809): counters, progress, error rows with row/column, error report download. */
export function ImportReport({
  state,
  status,
  fileName,
  totalRows,
  savedRows,
  errorCount,
  progress = 0,
  errors = [],
  failureMessage,
  onDownloadErrors,
  className,
  ...props
}: ImportReportProps) {
  const { t } = useTranslation();
  const titleId = React.useId();
  const counters: Array<{ key: string; value: string; danger?: boolean }> = [
    { key: 'rows', value: totalRows === null ? '—' : formatNumber(totalRows) },
    { key: 'saved', value: formatNumber(savedRows) },
    { key: 'errors', value: formatNumber(errorCount), danger: errorCount > 0 },
  ];
  return (
    <section
      data-slot='import-report'
      data-state={state}
      aria-labelledby={titleId}
      aria-busy={state === 'Running' || undefined}
      className={cn('flex w-full max-w-[560px] flex-col items-start gap-3 rounded-lg border border-border bg-card p-4', className)}
      {...props}
    >
      <div className='flex w-full items-center gap-2'>
        <FileSpreadsheet aria-hidden='true' className='size-[18px] shrink-0 text-foreground' />
        <h3 id={titleId} className='min-w-0 flex-1 truncate type-body-strong text-foreground'>
          {fileName}
        </h3>
        <StatusChip machine='import' status={status ?? STATE_STATUS[state]} />
      </div>
      <dl className='grid w-full grid-cols-3 gap-2'>
        {counters.map(c => (
          <div key={c.key} className='flex min-w-0 flex-col rounded-md bg-muted px-3 py-2'>
            <dt className='type-caption text-muted-foreground'>{t(`domain.import.${c.key}`)}</dt>
            <dd className={cn('type-heading-3 tabular-nums', c.danger ? 'text-destructive' : 'text-foreground')}>{c.value}</dd>
          </div>
        ))}
      </dl>
      {state === 'Running' ? (
        <Progress value={progress} aria-label={t('domain.import.progress', { percent: Math.round(progress) })} className='h-1.5 bg-muted' />
      ) : null}
      {state === 'WithErrors' && errors.length ? (
        <div className='w-full overflow-hidden rounded-md border border-border'>
          <Table>
            <TableHeader>
              <TableRow className='bg-muted hover:bg-muted'>
                <TableHead className='h-8 w-14 type-caption-strong text-muted-foreground'>{t('domain.import.row')}</TableHead>
                <TableHead className='h-8 w-px type-caption-strong text-muted-foreground'>{t('domain.import.column')}</TableHead>
                <TableHead className='h-8 type-caption-strong text-muted-foreground'>{t('domain.import.error')}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {errors.map(e => (
                <TableRow key={`${e.row}:${e.column}`}>
                  <TableCell className='type-mono tabular-nums'>{e.row}</TableCell>
                  <TableCell className='type-mono'>{e.column}</TableCell>
                  <TableCell className='type-body whitespace-normal'>{e.message}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      ) : null}
      {state === 'WithErrors' && onDownloadErrors ? (
        <Button type='button' variant='outline' size='sm' className='type-body-strong' onClick={onDownloadErrors}>
          <Download aria-hidden='true' />
          {t('domain.import.download')}
        </Button>
      ) : null}
      {state === 'Failed' && failureMessage ? (
        <p role='alert' className='flex items-center gap-1.5 type-caption text-destructive'>
          <CircleAlert aria-hidden='true' className='size-3.5 shrink-0' />
          {failureMessage}
        </p>
      ) : null}
    </section>
  );
}

ImportReport.displayName = 'ImportReport';
