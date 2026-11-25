import { createColumnHelper } from '@tanstack/react-table';
import { Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useConnectionQuery,
  useFieldMappingQuery,
  useSaveFieldMappingMutation,
  type FieldMappingRow,
} from '@/api/company';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, TextCell } from '@/components/data/DataTableCells';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatNumber } from '@/lib/format';
import { DetailPage, type StateFrameProps } from '@/patterns';

import { companyError } from '../common';

const FIELDS: FieldMappingRow['field'][] = ['externalSku', 'offerName', 'gtin', 'netPrice', 'moq', 'warehouse'];
/** The validation rule follows the target field. */
const FIELD_RULE: Record<FieldMappingRow['field'], FieldMappingRow['rule']> = {
  externalSku: 'single',
  offerName: null,
  gtin: 'catalogCheck',
  netPrice: 'decimalComma',
  moq: 'integer',
  warehouse: 'warehouseCode',
};

const column = createColumnHelper<FieldMappingRow>();

/** SCR-808 Mapowanie pól (`/company/integrations/$connectionId/mapping`, OWN). */
export function MappingScreen({ connectionId }: { connectionId: string }) {
  const { t } = useTranslation();
  const connectionQuery = useConnectionQuery(connectionId);
  useCrumbLabel(connectionQuery.data?.name);
  const mappingQuery = useFieldMappingQuery(connectionId);
  const save = useSaveFieldMappingMutation();
  const mapping = mappingQuery.data;
  const [rows, setRows] = React.useState<FieldMappingRow[] | null>(null);

  React.useEffect(() => {
    if (mapping && !rows) setRows(mapping.columns);
  }, [mapping, rows]);

  const { reset, isError } = save;
  const setField = React.useCallback(
    (columnName: string, field: FieldMappingRow['field']) => {
      setRows((prev) => (prev ? prev.map((r) => (r.column === columnName ? { ...r, field, rule: FIELD_RULE[field] } : r)) : prev));
      if (isError) reset();
    },
    [isError, reset]
  );

  const columns = React.useMemo<DataTableColumn<FieldMappingRow>[]>(
    () => [
      column.accessor('column', {
        header: t('company.mapping.columns.column'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '150px', mobile: 'title' },
      }),
      column.accessor('field', {
        header: t('company.mapping.columns.field'),
        cell: (info) => (
          <Select value={info.getValue()} onValueChange={(value) => setField(info.row.original.column, value as FieldMappingRow['field'])}>
            <SelectTrigger size='sm' className='w-full max-w-44' aria-label={t('company.mapping.columns.fieldSelect', { column: info.row.original.column })}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {FIELDS.map((field) => (
                <SelectItem key={field} value={field}>
                  {t(`company.mapping.field.${field}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        ),
        enableSorting: false,
        meta: { width: '200px' },
      }),
      column.accessor('rule', {
        header: t('company.mapping.columns.rule'),
        cell: (info) => <TextCell>{info.getValue() ? t(`company.mapping.rule.${info.getValue()}`) : '—'}</TextCell>,
        enableSorting: false,
        meta: { width: '170px', mobile: 'subtitle' },
      }),
      column.accessor('example', {
        header: t('company.mapping.columns.example'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
      }),
    ],
    [setField, t]
  );

  const connectionName = connectionQuery.data?.name ?? t('company.crumbs.connection');
  const back = (
    <BackLink to='/company/integrations/$connectionId' params={{ connectionId }}>{connectionName}</BackLink>
  );
  const failed = mappingQuery.isError || connectionQuery.isError;
  const notFound = [mappingQuery.error, connectionQuery.error].some((e) => isApiError(e) && e.status === 404);
  const state: StateFrameProps | null = failed
    ? notFound
      ? { type: 'notFound', title: t('company.common.notFoundTitle'), description: t('company.common.notFoundDescription') }
      : { type: 'error', title: t('company.mapping.loadError'), onRetry: () => void mappingQuery.refetch() }
    : !mapping || !rows
      ? { type: 'loading' }
      : null;

  const duplicate = rows ? new Set(rows.map((r) => r.field)).size !== rows.length : false;
  const saveError = companyError(t, save.error);

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: t('company.mapping.title'),
        subtitle: mapping
          ? t('company.mapping.meta', { file: mapping.fileName, separator: mapping.separator, encoding: mapping.encoding, rows: formatNumber(mapping.rows) })
          : undefined,
        actions: (
          <Button
            disabled={!mapping || !rows || duplicate}
            loading={save.isPending}
            onClick={() => mapping && rows && save.mutate({ ...mapping, columns: rows }, { onSuccess: () => toast.success(t('company.mapping.saved')) })}
          >
            <Save aria-hidden />
            {t('company.mapping.save')}
          </Button>
        ),
      }}
      state={state}
      above={
        saveError ? (
          <Notice tone='danger' layout='banner' title={saveError.title}>
            {saveError.description}
          </Notice>
        ) : duplicate ? (
          <Notice tone='warning' title={t('company.mapping.duplicate')} />
        ) : null
      }
      layoutClassName='lg:grid-cols-[minmax(0,1fr)_380px]'
      aside={
        mapping ? (
          <>
            <Section title={t('company.mapping.match.title')} contentClassName='flex flex-col gap-2 pt-2'>
              <KeyValueList
                items={[
                  { id: 'matched', label: t('company.mapping.match.matched'), value: formatNumber(mapping.match.matched) },
                  { id: 'new', label: t('company.mapping.match.newOffers'), value: formatNumber(mapping.match.newOffers) },
                  {
                    id: 'missing',
                    label: t('company.mapping.match.missingGtin'),
                    value: <span className={mapping.match.missingGtin > 0 ? 'text-status-warning-fg' : undefined}>{formatNumber(mapping.match.missingGtin)}</span>,
                  },
                ]}
              />
              <div className='flex flex-col gap-1.5'>
                <div className='flex items-center justify-between type-caption'>
                  <span id='mapping-coverage' className='text-muted-foreground'>
                    {t('company.mapping.match.coverage')}
                  </span>
                  <span className='type-caption-strong text-foreground'>{formatNumber(mapping.match.coveragePct, { maximumFractionDigits: 1 })} %</span>
                </div>
                <Progress value={mapping.match.coveragePct} aria-labelledby='mapping-coverage' className='h-2 bg-muted' />
              </div>
            </Section>
            <Notice tone='info' title={t('company.mapping.preview.title')}>
              {t('company.mapping.preview.text')}
            </Notice>
          </>
        ) : undefined
      }
    >
      <Section title={t('company.mapping.columns.title')}>
        <DataTable label={t('company.mapping.columns.tableLabel')} columns={columns} data={rows ?? []} getRowId={(row) => row.column} />
      </Section>
    </DetailPage>
  );
}
