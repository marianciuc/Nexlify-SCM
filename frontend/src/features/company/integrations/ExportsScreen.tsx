import { createColumnHelper } from '@tanstack/react-table';
import { Check, Download } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useCreateExportMutation,
  useExportsQuery,
  type ExportFormat,
  type ExportJob,
  type ExportKind,
} from '@/api/company';
import { downloadExportFile } from '@/api/company/export-file';
import { fixturesEnabled } from '@/api/fixtures-mode';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { downloadCsv } from '@/lib/csv';
import { currentLanguage, formatDateTime, formatNumber, intlLocale } from '@/lib/format';
import { StateFrame } from '@/patterns';

import { companyError } from '../common';

const KINDS: ExportKind[] = ['INVOICES', 'ORDERS', 'STOCK'];
const FORMATS: ExportFormat[] = ['XLSX', 'CSV'];

/** Last 12 months as `YYYY-MM`, newest first. */
function periodOptions(): { value: string; label: string }[] {
  const formatter = new Intl.DateTimeFormat(intlLocale(currentLanguage()), { month: 'long', year: 'numeric' });
  const now = new Date();
  return Array.from({ length: 12 }, (_, i) => {
    const date = new Date(now.getFullYear(), now.getMonth() - i, 1);
    const label = formatter.format(date);
    return { value: `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`, label: label.charAt(0).toUpperCase() + label.slice(1) };
  });
}

const column = createColumnHelper<ExportJob>();

/** SCR-812 Eksporty (`/company/integrations/exports`, OWN CFN). */
export function ExportsScreen() {
  const { t } = useTranslation();
  const query = useExportsQuery();
  const create = useCreateExportMutation();
  const periods = React.useMemo(periodOptions, []);
  const [kind, setKind] = React.useState<ExportKind>('INVOICES');
  const [period, setPeriod] = React.useState(periods[0]!.value);
  const [format, setFormat] = React.useState<ExportFormat>('XLSX');
  const jobs = React.useMemo(() => query.data ?? [], [query.data]);

  // Live: the generated file from integration (`GET /api/v1/exports/{id}/file`). Fixtures: a header-only CSV.
  const download = React.useCallback(
    (job: ExportJob) => {
      toast.info(t('company.common.downloading', { name: job.fileName }));
      if (!fixturesEnabled()) {
        downloadExportFile(job).catch(() => toast.error(t('company.exports.downloadFailed')));
        return;
      }
      downloadCsv(job.fileName.replace(/\.[a-z]+$/i, ''), ['document', 'date', 'counterparty', 'net'].map((key) => t(`company.exports.csv.${key}`)), []);
    },
    [t]
  );

  const columns = React.useMemo<DataTableColumn<ExportJob>[]>(
    () => [
      column.accessor('fileName', {
        header: t('company.exports.history.columns.file'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('kind', {
        header: t('company.exports.history.columns.kind'),
        cell: (info) => <TextCell>{t(`company.exports.kind.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '180px', mobile: 'subtitle' },
      }),
      column.accessor('period', {
        header: t('company.exports.history.columns.period'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '140px' },
      }),
      column.accessor('createdAt', {
        header: t('company.exports.history.columns.created'),
        cell: (info) => <TextCell>{formatDateTime(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '170px' },
      }),
      column.accessor('sizeKb', {
        header: t('company.exports.history.columns.size'),
        cell: (info) => <NumberCell>{formatNumber(info.getValue())} KB</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '100px' },
      }),
      column.accessor('status', {
        header: t('company.exports.history.columns.status'),
        cell: () => <StatusChip tone='success' icon={Check} label={t('company.exports.history.ready')} />,
        enableSorting: false,
        meta: { type: 'status', width: '120px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('company.exports.download'), icon: Download, onSelect: () => download(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [download, t]
  );

  const createError = companyError(t, create.error);
  const empty = query.isSuccess && jobs.length === 0;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        title={t('company.exports.title')}
        subtitle={t('company.exports.subtitle')}
        actions={
          <Button
            loading={create.isPending}
            onClick={() =>
              create.mutate(
                { kind, period, format },
                {
                  onSuccess: (job) => {
                    toast.success(t('company.exports.ready'));
                    download(job);
                  },
                }
              )
            }
          >
            <Download aria-hidden />
            {t('company.exports.create')}
          </Button>
        }
      />
      {createError ? (
        <Notice tone='danger' layout='banner' title={createError.title}>
          {createError.description}
        </Notice>
      ) : null}
      {query.isError ? (
        <StateFrame type='error' title={t('company.exports.loadError')} onRetry={() => void query.refetch()} />
      ) : empty && !create.isPending ? (
        <>
          <ExportForm kind={kind} period={period} format={format} periods={periods} onKind={setKind} onPeriod={setPeriod} onFormat={setFormat} />
          <EmptyState size='page' title={t('company.exports.emptyTitle')} />
        </>
      ) : (
        <>
          <ExportForm kind={kind} period={period} format={format} periods={periods} onKind={setKind} onPeriod={setPeriod} onFormat={setFormat} />
          <Section title={t('company.exports.history.title')}>
            <DataTable label={t('company.exports.history.tableLabel')} columns={columns} data={jobs} getRowId={(row) => row.id} loading={query.isLoading} loadingRows={3} />
          </Section>
        </>
      )}
    </div>
  );
}

function ExportForm({
  kind,
  period,
  format,
  periods,
  onKind,
  onPeriod,
  onFormat,
}: {
  kind: ExportKind;
  period: string;
  format: ExportFormat;
  periods: { value: string; label: string }[];
  onKind: (kind: ExportKind) => void;
  onPeriod: (period: string) => void;
  onFormat: (format: ExportFormat) => void;
}) {
  const { t } = useTranslation();
  return (
    <Section title={t('company.exports.form.title')} contentClassName='grid gap-4 pt-3 md:grid-cols-3'>
      <Field label={t('company.exports.form.kind')}>
        <Select value={kind} onValueChange={(value) => onKind(value as ExportKind)}>
          <SelectTrigger className='w-full md:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {KINDS.map((option) => (
              <SelectItem key={option} value={option}>
                {t(`company.exports.kindOption.${option}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('company.exports.form.period')}>
        <Select value={period} onValueChange={onPeriod}>
          <SelectTrigger className='w-full md:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {periods.map((option) => (
              <SelectItem key={option.value} value={option.value}>
                {option.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('company.exports.form.format')}>
        <Select value={format} onValueChange={(value) => onFormat(value as ExportFormat)}>
          <SelectTrigger className='w-full md:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {FORMATS.map((option) => (
              <SelectItem key={option} value={option}>
                {option}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
    </Section>
  );
}
