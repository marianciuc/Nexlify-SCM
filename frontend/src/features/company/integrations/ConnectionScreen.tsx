import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight, Ban, Columns3, RefreshCw, ShieldCheck, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useConnectionQuery,
  useHasFeature,
  useImportJobsQuery,
  useRevokeConnectionKeyMutation,
  type CreatedConnection,
  type ImportJob,
} from '@/api/company';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDate, formatDateTime, formatNumber } from '@/lib/format';
import { DetailPage, type StateFrameProps } from '@/patterns';

import { companyError } from '../common';

import { API_FEATURE, openApiUpgrade } from './api-plan';
import { ApiKeyDialog } from './ApiKeyDialog';
import { ApiPlanNotice } from './ApiPlanNotice';
import { ImportFileDialog, ImportStatusChip } from './ImportFileDialog';
import { RotateKeyDialog } from './RotateKeyDialog';

const column = createColumnHelper<ImportJob>();

/** SCR-807 Połączenie — szczegóły (`/company/integrations/$connectionId`, OWN). */
export function ConnectionScreen({ connectionId }: { connectionId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const connectionQuery = useConnectionQuery(connectionId);
  useCrumbLabel(connectionQuery.data?.name);
  const importsQuery = useImportJobsQuery(connectionId);
  const revoke = useRevokeConnectionKeyMutation();
  const importDialog = useUrlDialog('DLG-810');
  const revokeDialog = useUrlDialog('DLG-011');
  const rotateDialog = useUrlDialog('DLG-815');
  const hasApi = useHasFeature(API_FEATURE);
  // the new secret exists only in the response of the rotation: not URL-addressable, shown once
  const [rotated, setRotated] = React.useState<CreatedConnection | null>(null);
  const connection = connectionQuery.data;

  const openReport = React.useCallback(
    (job: ImportJob) => void navigate({ to: '/company/integrations/imports/$jobId', params: { jobId: job.id }, search: {} }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<ImportJob>[]>(
    () => [
      column.accessor('fileName', {
        header: t('company.connection.history.columns.file'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('kind', {
        header: t('company.connection.history.columns.type'),
        cell: (info) => <TextCell>{t(`company.integrations.kind.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '104px' },
      }),
      column.accessor('createdAt', {
        header: t('company.connection.history.columns.date'),
        cell: (info) => <TextCell title={formatDateTime(info.getValue())}>{formatDateTime(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '150px', mobile: 'subtitle' },
      }),
      column.accessor('totalRows', {
        header: t('company.connection.history.columns.rows'),
        cell: (info) => <NumberCell>{info.getValue() === null ? '—' : formatNumber(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', align: 'left', width: '84px' },
      }),
      column.accessor('errorCount', {
        header: t('company.connection.history.columns.errors'),
        cell: (info) => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', align: 'left', width: '72px' },
      }),
      column.accessor('status', {
        header: t('company.connection.history.columns.status'),
        cell: (info) => <ImportStatusChip job={info.row.original} />,
        enableSorting: false,
        meta: { type: 'status', width: '170px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('company.connection.history.open'), icon: ArrowUpRight, onSelect: () => openReport(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openReport, t]
  );

  const back = <BackLink to='/company/integrations'>{t('company.connection.back')}</BackLink>;
  const state: StateFrameProps | null = connectionQuery.isError
    ? isApiError(connectionQuery.error) && connectionQuery.error.status === 404
      ? { type: 'notFound', title: t('company.common.notFoundTitle'), description: t('company.common.notFoundDescription') }
      : { type: 'error', title: t('company.connection.loadError'), onRetry: () => void connectionQuery.refetch() }
    : !connection
      ? { type: 'loading' }
      : null;

  if (state || !connection) {
    return (
      <DetailPage header={{ eyebrow: back, title: t('company.crumbs.connection') }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const active = connection.status === 'ACTIVE';
  const scopes = connection.scopes.map((s) => t(`company.integrations.scope.${s}`)).join(', ');

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: connection.name,
          status: <StatusChip machine='integrationConnection' status={connection.status} size='md' data-connection-status={connection.status} />,
          subtitle: t('company.connection.meta', {
            type: t(`company.integrations.type.${connection.type}`),
            date: formatDate(connection.createdAt),
            author: connection.createdBy,
          }),
          actions: (
            <>
              <Button variant='outline' disabled={!active} onClick={hasApi ? rotateDialog.openDialog : openApiUpgrade} data-testid='rotate-key'>
                <RefreshCw aria-hidden />
                {t('company.connection.rotate')}
              </Button>
              <Button variant='ghost' disabled={!active} onClick={revokeDialog.openDialog}>
                <Ban aria-hidden />
                {t('company.connection.revoke')}
              </Button>
              <Button variant='outline' onClick={() => void navigate({ to: '/company/integrations/$connectionId/mapping', params: { connectionId }, search: {} })}>
                <Columns3 aria-hidden />
                {t('company.connection.mapping')}
              </Button>
              <Button disabled={!active} onClick={importDialog.openDialog}>
                <Upload aria-hidden />
                {t('company.connection.importFile')}
              </Button>
            </>
          ),
        }}
        layoutClassName='lg:grid-cols-[minmax(0,1fr)_380px]'
        aside={
          <Section title={t('company.connection.key.title')} contentClassName='flex flex-col gap-3 pt-2'>
            <KeyValueList
              items={[
                { id: 'key', label: t('company.connection.key.key'), value: connection.keyMask, mono: true },
                { id: 'role', label: t('company.connection.key.role'), value: 'INTEGRATION_CLIENT' },
                { id: 'scope', label: t('company.connection.key.scope'), value: <span className='inline-block max-w-[220px]'>{t('company.connection.key.scopeRead', { scopes })}</span> },
                { id: 'limit', label: t('company.connection.key.limit'), value: t('company.connection.key.limitValue', { count: connection.rateLimitPerMinute }) },
                {
                  id: 'lastUsed',
                  label: t('company.connection.key.lastUsed'),
                  value: connection.lastUsedAt ? formatDateTime(connection.lastUsedAt) : t('company.connection.key.neverUsed'),
                },
                ...(connection.rotatedAt
                  ? [{ id: 'rotated', label: t('company.connection.key.rotated'), value: formatDateTime(connection.rotatedAt) }]
                  : []),
              ]}
            />
            {hasApi ? null : <ApiPlanNotice />}
            <InfoNote icon={ShieldCheck}>{t('company.connection.key.note')}</InfoNote>
          </Section>
        }
      >
        <Section title={t('company.connection.history.title')}>
          <DataTable
            label={t('company.connection.history.tableLabel')}
            columns={columns}
            data={importsQuery.data ?? []}
            getRowId={(row) => row.id}
            loading={importsQuery.isLoading}
            loadingRows={3}
            error={importsQuery.isError ? { title: t('company.common.loadError'), onRetry: () => void importsQuery.refetch() } : null}
            empty={<EmptyState size='inline' title={t('company.connection.history.empty')} />}
            onRowClick={openReport}
          />
        </Section>
      </DetailPage>
      <RotateKeyDialog
        open={rotateDialog.open}
        onOpenChange={rotateDialog.onOpenChange}
        connection={connection}
        onRotated={(result) => {
          rotateDialog.closeDialog();
          setRotated(result);
        }}
      />
      <ApiKeyDialog created={rotated} onConfirm={() => setRotated(null)} />
      <ImportFileDialog open={importDialog.open} onOpenChange={importDialog.onOpenChange} connectionId={connectionId} />
      <ConfirmDialog
        open={revokeDialog.open}
        onOpenChange={revokeDialog.onOpenChange}
        type='destructive'
        title={t('company.connection.revokeDialog.title', { key: connection.keyMask })}
        description={t('company.connection.revokeDialog.description', { name: connection.name })}
        confirmLabel={t('company.connection.revokeDialog.confirm')}
        cancelLabel={t('company.connection.revokeDialog.cancel')}
        onConfirm={() =>
          revoke.mutateAsync(connectionId).then(
            () => toast.success(t('company.connection.revokeDialog.done')),
            (error: unknown) => {
              // a 402 plan restriction is answered by the global upgrade dialog: no second (generic) toast
              if (!isPlanRestriction(error)) toast.error(companyError(t, error)?.title ?? t('company.errors.generic.title'));
              throw error;
            }
          )
        }
      />
    </>
  );
}
