import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowRight, ArrowUpRight, Ban, Check, Columns3, Copy, FileSpreadsheet, FileText, KeyRound, Plus, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useConnectionsQuery,
  useCreateConnectionMutation,
  useImportJobsQuery,
  useIntegrationsSummaryQuery,
  type ConnectionType,
  type CreatedConnection,
  type IntegrationConnection,
  type IntegrationScope,
} from '@/api/company';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Field } from '@/components/forms';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { FormDialog } from '@/components/overlays/FormDialog';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Notice } from '@/features/supplier/common';
import { formatDateTime, formatNumber } from '@/lib/format';
import { StateFrame } from '@/patterns';

import { CheckRow, CodeWell, InfoDialog, companyError, useCopyToClipboard } from '../common';

import { ImportFileDialog, ImportStatusChip } from './ImportFileDialog';

const TYPES: ConnectionType[] = ['CSV_API', 'JSON_API', 'CSV'];
const SCOPES: IntegrationScope[] = ['OFFERS', 'RECEIPTS', 'ORDERS'];

const column = createColumnHelper<IntegrationConnection>();

export function ConnectionStatusChip({ status, size }: { status: IntegrationConnection['status']; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  return status === 'ACTIVE' ? (
    <StatusChip tone='success' icon={Check} size={size} label={t('company.integrations.status.ACTIVE')} data-connection-status={status} />
  ) : (
    <StatusChip tone='neutral' icon={Ban} size={size} label={t('company.integrations.status.REVOKED')} data-connection-status={status} />
  );
}

/** SCR-806 Integracje (`/company/integrations`, OWN) with DLG-808 → DLG-809 and DLG-810. */
export function IntegrationsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const connectionsQuery = useConnectionsQuery();
  const summaryQuery = useIntegrationsSummaryQuery();
  const importsQuery = useImportJobsQuery();
  const newDialog = useUrlDialog('DLG-808');
  const importDialog = useUrlDialog('DLG-810');
  // DLG-809 is not URL-addressable on purpose: the secret exists only in the response of DLG-808.
  const [created, setCreated] = React.useState<CreatedConnection | null>(null);

  const connections = React.useMemo(() => connectionsQuery.data ?? [], [connectionsQuery.data]);
  const openConnection = React.useCallback(
    (c: IntegrationConnection) => void navigate({ to: '/company/integrations/$connectionId', params: { connectionId: c.id }, search: {} }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<IntegrationConnection>[]>(
    () => [
      column.accessor('name', {
        header: t('company.integrations.connections.columns.name'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('type', {
        header: t('company.integrations.connections.columns.type'),
        cell: (info) => <TextCell>{t(`company.integrations.type.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '120px' },
      }),
      column.accessor('scopes', {
        header: t('company.integrations.connections.columns.scope'),
        cell: (info) => <TextCell className='whitespace-normal'>{(info.getValue() as IntegrationScope[]).map((s) => t(`company.integrations.scope.${s}`)).join(', ')}</TextCell>,
        enableSorting: false,
        meta: { width: '220px', mobile: 'subtitle' },
      }),
      column.accessor('keyMask', {
        header: t('company.integrations.connections.columns.key'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '170px' },
      }),
      column.accessor('lastUsedAt', {
        header: t('company.integrations.connections.columns.lastUsed'),
        cell: (info) => <TextCell>{info.getValue() ? formatDateTime(info.getValue()) : t('company.integrations.connections.never')}</TextCell>,
        enableSorting: false,
        meta: { width: '160px' },
      }),
      column.accessor('status', {
        header: t('company.integrations.connections.columns.status'),
        cell: (info) => <ConnectionStatusChip status={info.getValue()} />,
        enableSorting: false,
        meta: { type: 'status', width: '140px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[
              { label: t('company.integrations.connections.open'), icon: ArrowUpRight, onSelect: () => openConnection(info.row.original) },
              {
                label: t('company.integrations.connections.mapping'),
                icon: Columns3,
                onSelect: () => void navigate({ to: '/company/integrations/$connectionId/mapping', params: { connectionId: info.row.original.id }, search: {} }),
              },
            ]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [navigate, openConnection, t]
  );

  const header = {
    title: t('company.integrations.title'),
    subtitle: t('company.integrations.subtitle'),
    actions: (
      <>
        <Button variant='outline' onClick={importDialog.openDialog}>
          <Upload aria-hidden />
          {t('company.integrations.importFile')}
        </Button>
        <Button onClick={newDialog.openDialog}>
          <Plus aria-hidden />
          {t('company.integrations.newConnection')}
        </Button>
      </>
    ),
  };

  const summary = summaryQuery.data;
  const firstActive = connections.find((c) => c.status === 'ACTIVE') ?? connections[0];
  const imports = (importsQuery.data ?? []).slice(0, 2);
  const empty = connectionsQuery.isSuccess && connections.length === 0;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader type='list' {...header} />
      {connectionsQuery.isError ? (
        <StateFrame type='error' title={t('company.integrations.loadError')} onRetry={() => void connectionsQuery.refetch()} />
      ) : empty ? (
        <EmptyState size='page' title={t('company.integrations.emptyTitle')} />
      ) : (
        <>
          <ul aria-label={t('company.integrations.cardsLabel')} className='grid grid-cols-1 gap-4 md:grid-cols-3'>
            <ShortcutCard
              title={t('company.integrations.cards.api.title')}
              text={
                summary
                  ? summary.activeKeys > 0
                    ? t('company.integrations.cards.api.text', { count: summary.activeKeys, date: summary.lastUsedAt ? formatDateTime(summary.lastUsedAt) : '—' })
                    : t('company.integrations.cards.api.textNone')
                  : '…'
              }
            >
              {firstActive ? (
                <Link to='/company/integrations/$connectionId' params={{ connectionId: firstActive.id }} className={buttonVariants({ variant: 'outline' })}>
                  <ArrowRight aria-hidden />
                  {t('company.integrations.cards.api.action')}
                </Link>
              ) : null}
            </ShortcutCard>
            <ShortcutCard
              title={t('company.integrations.cards.webhooks.title')}
              text={summary ? t('company.integrations.cards.webhooks.text', { count: summary.webhooks, pct: formatNumber(summary.deliveredPct, { maximumFractionDigits: 1 }) }) : '…'}
            >
              <Link to='/company/integrations/webhooks' className={buttonVariants({ variant: 'outline' })}>
                <ArrowRight aria-hidden />
                {t('company.integrations.cards.webhooks.action')}
              </Link>
            </ShortcutCard>
            <ShortcutCard title={t('company.integrations.cards.exports.title')} text={t('company.integrations.cards.exports.text')}>
              <Link to='/company/integrations/exports' className={buttonVariants({ variant: 'outline' })}>
                <ArrowRight aria-hidden />
                {t('company.integrations.cards.exports.action')}
              </Link>
            </ShortcutCard>
          </ul>
          <Section title={t('company.integrations.connections.title')}>
            <DataTable
              label={t('company.integrations.connections.tableLabel')}
              columns={columns}
              data={connections}
              getRowId={(row) => row.id}
              loading={connectionsQuery.isLoading}
              loadingRows={3}
              onRowClick={openConnection}
            />
          </Section>
          <Section title={t('company.integrations.recent.title')} contentClassName='pt-1 pb-2'>
            {importsQuery.isLoading ? (
              <StateFrame type='loading' size='section' loadingCount={2} />
            ) : imports.length === 0 ? (
              <p className='type-body py-3 text-muted-foreground'>{t('company.integrations.recent.empty')}</p>
            ) : (
              <ul className='divide-y divide-border'>
                {imports.map((job) => {
                  const Icon = /\.(csv|xlsx)$/i.test(job.fileName) ? FileSpreadsheet : FileText;
                  return (
                    <li key={job.id} className='flex items-center gap-3 py-3'>
                      <span aria-hidden className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                        <Icon className='size-4' />
                      </span>
                      <div className='flex min-w-0 flex-1 flex-col'>
                        <Link
                          to='/company/integrations/imports/$jobId'
                          params={{ jobId: job.id }}
                          aria-label={t('company.integrations.recent.open', { file: job.fileName })}
                          className='w-fit max-w-full truncate rounded-sm type-body-strong text-foreground underline-offset-4 outline-none hover:underline focus-visible:ring-2 focus-visible:ring-ring'
                        >
                          {job.fileName} · {job.connectionName}
                        </Link>
                        <span className='type-caption text-muted-foreground'>
                          {t('company.integrations.recent.meta', { date: formatDateTime(job.createdAt), count: job.totalRows ?? 0, formattedCount: formatNumber(job.totalRows ?? 0) })}
                        </span>
                      </div>
                      <ImportStatusChip job={job} withCount />
                    </li>
                  );
                })}
              </ul>
            )}
          </Section>
        </>
      )}
      <NewConnectionDialog
        open={newDialog.open}
        onOpenChange={newDialog.onOpenChange}
        onCreated={(result) => {
          newDialog.closeDialog();
          setCreated(result);
        }}
      />
      <ApiKeyDialog
        created={created}
        onConfirm={() => {
          const id = created?.connection.id;
          setCreated(null);
          if (id) void navigate({ to: '/company/integrations/$connectionId', params: { connectionId: id }, search: {} });
        }}
      />
      <ImportFileDialog open={importDialog.open} onOpenChange={importDialog.onOpenChange} />
    </div>
  );
}

function ShortcutCard({ title, text, children }: { title: string; text: string; children: React.ReactNode }) {
  return (
    <li className='flex min-w-0'>
      <Section title={title} className='w-full' contentClassName='flex flex-col items-start gap-3 pt-3'>
        <p className='type-body text-muted-foreground'>{text}</p>
        {children}
      </Section>
    </li>
  );
}

/** DLG-808 Nowe połączenie. */
function NewConnectionDialog({ open, onOpenChange, onCreated }: { open: boolean; onOpenChange: (open: boolean) => void; onCreated: (created: CreatedConnection) => void }) {
  const { t } = useTranslation();
  const create = useCreateConnectionMutation();
  const [name, setName] = React.useState('');
  const [type, setType] = React.useState<ConnectionType>('CSV_API');
  const [scopes, setScopes] = React.useState<IntegrationScope[]>(SCOPES);
  const [errors, setErrors] = React.useState<{ name?: string; scopes?: string }>({});
  const { reset } = create;

  React.useEffect(() => {
    if (open) {
      setName('');
      setType('CSV_API');
      setScopes(SCOPES);
      setErrors({});
      reset();
    }
  }, [open, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.integrations.newDialog.title')}
      description={t('company.integrations.newDialog.description')}
      submitLabel={
        <>
          <KeyRound aria-hidden />
          {t('company.integrations.newDialog.submit')}
        </>
      }
      submitting={create.isPending}
      error={companyError(t, create.error)}
      onSubmit={() => {
        const next = {
          name: name.trim() ? undefined : t('company.integrations.newDialog.validation.name'),
          scopes: scopes.length ? undefined : t('company.integrations.newDialog.validation.scopes'),
        };
        setErrors(next);
        if (next.name || next.scopes) return;
        create.mutate({ name, type, scopes: SCOPES.filter((s) => scopes.includes(s)) }, { onSuccess: onCreated });
      }}
    >
      <Field label={t('company.integrations.newDialog.name')} required error={errors.name}>
        <Input
          value={name}
          autoComplete='off'
          onChange={(e) => {
            setName(e.target.value);
            setErrors((prev) => ({ ...prev, name: undefined }));
          }}
        />
      </Field>
      <Field label={t('company.integrations.newDialog.type')} required hint={t('company.integrations.newDialog.typeHint')}>
        <Select value={type} onValueChange={(value) => setType(value as ConnectionType)}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {TYPES.map((option) => (
              <SelectItem key={option} value={option}>
                {t(`company.integrations.typeOption.${option}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <fieldset className='grid gap-3'>
        <legend className='mb-3 type-heading-3 text-foreground'>{t('company.integrations.newDialog.scopes')}</legend>
        {SCOPES.map((scope) => (
          <CheckRow
            key={scope}
            checked={scopes.includes(scope)}
            onCheckedChange={(checked) => {
              setScopes((prev) => (checked ? [...prev, scope] : prev.filter((s) => s !== scope)));
              setErrors((prev) => ({ ...prev, scopes: undefined }));
            }}
            label={t(`company.integrations.scopeOption.${scope}`)}
          />
        ))}
        {errors.scopes ? (
          <p role='alert' className='type-caption text-destructive'>
            {errors.scopes}
          </p>
        ) : null}
      </fieldset>
    </FormDialog>
  );
}

/** DLG-809 Klucz API — the secret is shown once; the only way out is "Zapisałem klucz" (→ SCR-807). */
function ApiKeyDialog({ created, onConfirm }: { created: CreatedConnection | null; onConfirm: () => void }) {
  const { t } = useTranslation();
  const copy = useCopyToClipboard();
  // Keep the last content while the dialog animates out.
  const lastRef = React.useRef<CreatedConnection | null>(null);
  if (created) lastRef.current = created;
  const shown = created ?? lastRef.current;

  return (
    <InfoDialog
      open={Boolean(created)}
      onOpenChange={() => undefined}
      dismissible={false}
      title={t('company.integrations.keyDialog.title')}
      description={shown ? t('company.integrations.keyDialog.description', { name: shown.connection.name }) : undefined}
      footer={
        <Button onClick={onConfirm}>
          <Check aria-hidden />
          {t('company.integrations.keyDialog.confirm')}
        </Button>
      }
    >
      <Notice tone='warning' title={t('company.integrations.keyDialog.warningTitle')}>
        {t('company.integrations.keyDialog.warningText')}
      </Notice>
      <CodeWell label={t('company.integrations.keyDialog.keyLabel')}>{shown?.secret}</CodeWell>
      <Button variant='outline' className='justify-self-start' onClick={() => shown && void copy(shown.secret, t('company.integrations.keyDialog.copied'))}>
        <Copy aria-hidden />
        {t('company.integrations.keyDialog.copy')}
      </Button>
    </InfoDialog>
  );
}
