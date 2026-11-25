import { createColumnHelper } from '@tanstack/react-table';
import {
  CircleDashed,
  Download,
  Info,
  ListCollapse,
  Plus,
  RefreshCw,
  TriangleAlert,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  isImportRunning,
  useImportJobQuery,
  type ImportJob,
  type ImportRowIssue,
} from '@/api/company';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { ImportReport, importReportState } from '@/components/domain/platform';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { formatDateTime, formatNumber } from '@/lib/format';
import { DetailPage, type StateFrameProps } from '@/patterns';

import { InfoDialog } from '../common';

import { ImportFileDialog } from './ImportFileDialog';

const column = createColumnHelper<ImportRowIssue>();

/** SCR-809 Raport importu (`/company/integrations/imports/$jobId`, OWN WSV) with DLG-811 Błąd wiersza. */
export function ImportReportScreen({ jobId }: { jobId: string }) {
  const { t } = useTranslation();
  const query = useImportJobQuery(jobId);
  const retryDialog = useUrlDialog('DLG-810');
  const rowDialog = useUrlDialog('DLG-811');
  const [issueRow, setIssueRow] = React.useState<number | null>(null);
  const job = query.data;
  useCrumbLabel(job && t('company.importReport.title', { id: job.id }));

  const openIssue = React.useCallback(
    (issue: ImportRowIssue) => {
      setIssueRow(issue.row);
      rowDialog.openDialog();
    },
    [rowDialog]
  );

  const columns = React.useMemo<DataTableColumn<ImportRowIssue>[]>(
    () => [
      column.accessor('row', {
        header: t('company.importReport.issues.columns.row'),
        cell: (info) => <TextCell className='tabular-nums'>{formatNumber(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '80px' },
      }),
      column.accessor('sku', {
        header: t('company.importReport.issues.columns.sku'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '110px', mobile: 'subtitle' },
      }),
      column.accessor('code', {
        header: t('company.importReport.issues.columns.code'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '170px', mobile: 'trailing' },
      }),
      column.accessor('message', {
        header: t('company.importReport.issues.columns.description'),
        cell: (info) => <TextCell className='whitespace-normal'>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('hint', {
        header: t('company.importReport.issues.columns.fix'),
        cell: (info) => <TextCell className='whitespace-normal'>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '220px' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('company.importReport.issues.details'), icon: ListCollapse, onSelect: () => openIssue(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openIssue, t]
  );

  const state: StateFrameProps | null = query.isError
    ? isApiError(query.error) && query.error.status === 404
      ? { type: 'notFound', title: t('company.common.notFoundTitle'), description: t('company.common.notFoundDescription') }
      : { type: 'error', title: t('company.importReport.loadError'), onRetry: () => void query.refetch() }
    : !job
      ? { type: 'loading' }
      : null;

  if (state || !job) {
    return (
      <DetailPage header={{ eyebrow: <BackLink to='/company/integrations'>{t('company.connection.back')}</BackLink>, title: t('company.importReport.title', { id: jobId }) }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const running = isImportRunning(job);
  const withErrors = job.status === 'COMPLETED_WITH_ERRORS';
  const saved = job.created + job.updated;
  const downloadErrors = () => {
    const name = t('company.importReport.csvFile', { id: job.id });
    downloadCsv(
      name,
      ['row', 'sku', 'column', 'code', 'description', 'fix'].map((key) => t(`company.importReport.csv.${key}`)),
      job.issues.map((i) => [i.row, i.sku, i.column, i.code, i.message, i.hint])
    );
    toast.info(t('company.common.downloading', { name: t('company.importReport.downloadErrors') }));
  };
  const issue = job.issues.find((i) => i.row === issueRow) ?? job.issues[1] ?? job.issues[0];

  return (
    <>
      <DetailPage
        header={{
          eyebrow: (
            <BackLink to='/company/integrations/$connectionId' params={{ connectionId: job.connectionId }}>{job.connectionName}</BackLink>
          ),
          title: t('company.importReport.title', { id: job.id }),
          status: <StatusChip machine='import' status={job.status} size='md' data-import-status={job.status} />,
          subtitle: [job.fileName, job.connectionName, formatDateTime(job.createdAt), job.dryRun ? t('company.importReport.dryRun') : null].filter(Boolean).join(' · '),
          actions: (
            <>
              <Button variant='outline' disabled={job.issues.length === 0} onClick={downloadErrors}>
                <Download aria-hidden />
                {t('company.importReport.downloadErrors')}
              </Button>
              <Button disabled={running} onClick={retryDialog.openDialog}>
                <RefreshCw aria-hidden />
                {t('company.importReport.retry')}
              </Button>
            </>
          ),
        }}
        above={<ReportBanner job={job} saved={saved} />}
      >
        <ImportReport
          className='max-w-none'
          state={importReportState(job.status)}
          status={job.status}
          fileName={job.fileName}
          totalRows={job.totalRows}
          savedRows={saved}
          errorCount={job.errorCount}
          progress={job.progress}
          errors={job.issues.slice(0, 3).map((i) => ({ row: i.row, column: i.column, message: i.message }))}
          failureMessage={job.status === 'REJECTED' ? (job.failureMessage ?? t('company.importReport.banner.rejected.text')) : job.status === 'FAILED' ? t('company.importReport.banner.failed.text', { id: job.correlationId ?? '—' }) : undefined}
          onDownloadErrors={job.issues.length ? downloadErrors : undefined}
        />
        {running ? null : (
          <KpiGrid label={t('company.importReport.kpi.label')}>
            <KpiCard label={t('company.importReport.kpi.created')} icon={Plus} value={formatNumber(job.created)} comparison={t('company.importReport.kpi.createdNote')} />
            <KpiCard label={t('company.importReport.kpi.updated')} icon={RefreshCw} value={formatNumber(job.updated)} comparison={t('company.importReport.kpi.updatedNote')} />
            <KpiCard label={t('company.importReport.kpi.skipped')} icon={CircleDashed} value={formatNumber(job.skipped)} comparison={t('company.importReport.kpi.skippedNote')} />
            <KpiCard label={t('company.importReport.kpi.errors')} icon={TriangleAlert} value={formatNumber(job.errorCount)} comparison={t('company.importReport.kpi.errorsNote')} />
          </KpiGrid>
        )}
        {withErrors && job.issues.length > 0 ? (
          <Section title={t('company.importReport.issues.title', { count: job.errorCount })} description={t('company.importReport.issues.description')}>
            <DataTable label={t('company.importReport.issues.tableLabel')} columns={columns} data={job.issues} getRowId={(row) => String(row.row)} onRowClick={openIssue} />
          </Section>
        ) : null}
      </DetailPage>
      <ImportFileDialog open={retryDialog.open} onOpenChange={retryDialog.onOpenChange} connectionId={job.connectionId} />
      {issue ? <RowIssueDialog open={rowDialog.open} onOpenChange={rowDialog.onOpenChange} issue={issue} fileName={job.fileName} /> : null}
    </>
  );
}

/** State strip of the report (Figma SCR-809 · Stan L1 / S1 / X1 / X2). */
function ReportBanner({ job, saved }: { job: ImportJob; saved: number }) {
  const { t } = useTranslation();
  if (isImportRunning(job)) {
    return (
      <Notice tone='info' layout='banner' title={t('company.importReport.banner.running.title')}>
        {t('company.importReport.banner.running.text', {
          id: job.id,
          rows: job.totalRows === null ? '—' : formatNumber(job.totalRows),
          stage: t(`company.importReport.banner.stage.${job.status as 'VALIDATING' | 'APPLYING' | 'RECEIVED'}`),
          percent: job.progress,
        })}
      </Notice>
    );
  }
  if (job.status === 'COMPLETED_WITH_ERRORS') {
    return (
      <Notice tone='info' layout='banner' title={t('company.importReport.banner.withErrors.title')}>
        {t('company.importReport.banner.withErrors.text', { saved: formatNumber(saved), errors: formatNumber(job.errorCount) })}
      </Notice>
    );
  }
  if (job.status === 'REJECTED') {
    return (
      <Notice tone='danger' layout='banner' title={t('company.importReport.banner.rejected.title')}>
        {job.failureMessage ?? t('company.importReport.banner.rejected.text')}
      </Notice>
    );
  }
  if (job.status === 'FAILED') {
    return (
      <Notice tone='danger' layout='banner' title={t('company.importReport.banner.failed.title')}>
        {t('company.importReport.banner.failed.text', { id: job.correlationId ?? '—' })}
      </Notice>
    );
  }
  return null;
}

/** DLG-811 Błąd wiersza — raw row values, error code and how to fix it. */
function RowIssueDialog({ open, onOpenChange, issue, fileName }: { open: boolean; onOpenChange: (open: boolean) => void; issue: ImportRowIssue; fileName: string }) {
  const { t } = useTranslation();
  return (
    <InfoDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.importReport.rowDialog.title', { row: formatNumber(issue.row) })}
      description={t('company.importReport.rowDialog.description', { file: fileName, sku: issue.sku })}
      footer={<Button onClick={() => onOpenChange(false)}>{t('company.common.close')}</Button>}
    >
      <KeyValueList
        items={issue.values.map((v) => ({
          id: v.column,
          label: v.column,
          value: v.column === issue.column ? <span className='font-mono font-normal text-destructive'>{v.value}</span> : v.value,
          mono: v.column === 'sku',
        }))}
      />
      <Notice tone='danger' title={issue.code}>
        {issue.detail}
      </Notice>
      <InfoNote icon={Info}>{issue.fix}</InfoNote>
    </InfoDialog>
  );
}
