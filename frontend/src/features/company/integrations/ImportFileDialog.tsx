import { useNavigate } from '@tanstack/react-router';
import { Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useConnectionsQuery,
  useStartImportMutation,
  type ImportJob,
  type IntegrationScope,
  type StartImportInput,
} from '@/api/company';
import { Notice } from '@/components/feedback/Notice';
import {
  Field,
  FileUpload,
  SwitchField,
  formatFileSize,
  type FileRejection,
  type UploadItem,
} from '@/components/forms';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { StatusChip } from '@/components/status';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatNumber } from '@/lib/format';

import { companyError } from '../common';

import { estimateImportRows } from './importFile';

/** DLG-810 · Stan X1: CSV / JSON / EDIFACT ORDERS D96A (.edi, kind ORDERS) / XLSX. */
const IMPORT_ACCEPT = [
  'text/csv',
  'application/json',
  'application/edifact',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
] as const;
const KIND_SLUG: Record<IntegrationScope, string> = {
  OFFERS: 'oferty',
  RECEIPTS: 'przyjecia',
  ORDERS: 'zamowienia',
  PRICE: 'ceny',
  LOCATION: 'lokalizacje',
};


/** Import status chip with the row-error count ("Z błędami (14)") used in lists. */
export function ImportStatusChip({ job, withCount = false }: { job: Pick<ImportJob, 'status' | 'errorCount'>; withCount?: boolean }) {
  const { t } = useTranslation();
  const label =
    job.status === 'COMPLETED_WITH_ERRORS'
      ? withCount
        ? t('company.integrations.importStatus.withErrors', { count: job.errorCount })
        : t('company.integrations.importStatus.withErrorsShort')
      : undefined;
  return <StatusChip machine='import' status={job.status} label={label} data-import-status={job.status} />;
}

interface SelectedFile {
  item: UploadItem;
  rows: number;
  /** What the import job receives (svc-integration parses the file server-side). */
  payload: Pick<StartImportInput, 'content' | 'contentBase64' | 'encoding'>;
}

/** UTF-8 text when the bytes decode cleanly, otherwise base64 for a server-side windows-1250 decode (Polish ERPs). */
async function readImportFile(file: File): Promise<{ text: string | null; payload: SelectedFile['payload'] }> {
  const bytes = new Uint8Array(await file.arrayBuffer());
  try {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
    return { text, payload: { content: text } };
  } catch {
    let binary = '';
    for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
    return { text: null, payload: { contentBase64: btoa(binary), encoding: 'windows-1250' } };
  }
}

/**
 * Default Idempotency-Key: readable (date + kind) and unique per dialog session — the per-tab sequence restarts
 * after a reload, so a time stamp keeps a new file from colliding with an earlier job's key (409/422).
 */
const todayKey = (kind: IntegrationScope, sequence: number, opened: Date = new Date()) => {
  const date = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(opened);
  const time = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw', hour: '2-digit', minute: '2-digit', second: '2-digit' })
    .format(opened)
    .replace(/:/g, '');
  return `imp-${date}-${KIND_SLUG[kind]}-${time}-${String(sequence).padStart(2, '0')}`;
}

export interface ImportFileDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Fixed connection (SCR-807 / SCR-809); without it the user picks one of the active connections. */
  connectionId?: string;
}

/** DLG-810 Import pliku → navigates to the import report (SCR-809) of the created job. */
export function ImportFileDialog({ open, onOpenChange, connectionId }: ImportFileDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const connectionsQuery = useConnectionsQuery();
  const start = useStartImportMutation();
  const active = React.useMemo(() => (connectionsQuery.data ?? []).filter((c) => c.status === 'ACTIVE'), [connectionsQuery.data]);

  const [selectedConnection, setSelectedConnection] = React.useState('');
  const [kind, setKind] = React.useState<IntegrationScope>('OFFERS');
  const [file, setFile] = React.useState<SelectedFile | null>(null);
  const [key, setKey] = React.useState('');
  const [keyTouched, setKeyTouched] = React.useState(false);
  const [dryRun, setDryRun] = React.useState(false);
  const [rejection, setRejection] = React.useState<OperationError | null>(null);
  const [sequence, setSequence] = React.useState(1);
  const { reset } = start;

  const connection = active.find((c) => c.id === (connectionId ?? selectedConnection)) ?? (connectionId ? undefined : active[0]);
  const scopes = React.useMemo(() => connection?.scopes ?? [], [connection]);

  React.useEffect(() => {
    if (!open) return;
    setFile(null);
    setKeyTouched(false);
    setDryRun(false);
    setRejection(null);
    // A new dialog session is a new user action → a new key (the same key would return the previous job).
    setSequence((n) => n + 1);
    reset();
  }, [open, reset]);

  React.useEffect(() => {
    if (scopes.length && !scopes.includes(kind)) setKind(scopes[0]!);
  }, [scopes, kind]);

  React.useEffect(() => {
    if (!keyTouched) setKey(todayKey(kind, sequence));
  }, [kind, keyTouched, sequence]);

  const onFiles = async (files: File[]) => {
    const picked = files[0];
    if (!picked) return;
    setRejection(null);
    let rows = Math.max(1, Math.round(picked.size / 330));
    let payload: SelectedFile['payload'] = {};
    try {
      const read = await readImportFile(picked);
      payload = read.payload;
      const estimated = read.text === null ? null : estimateImportRows(picked.name, read.text);
      if (estimated !== null) rows = estimated;
    } catch {
      // keep the size-based estimate; the service rejects the job with IMPORT_CONTENT_MISSING
    }
    setFile({ item: { id: `${picked.name}-${picked.size}`, name: picked.name, size: picked.size, status: 'done', progress: 100 }, rows, payload });
  };

  const onRejected = (_file: File, reason: FileRejection) => {
    setFile(null);
    setRejection(
      reason.code === 'too-large'
        ? { title: t('company.integrations.importDialog.tooLarge.title'), description: t('company.integrations.importDialog.tooLarge.description', { size: reason.size }) }
        : { title: t('company.integrations.importDialog.badType.title'), description: t('company.integrations.importDialog.badType.description') }
    );
  };

  const noConnection = connectionsQuery.isSuccess && !connection;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.integrations.importDialog.title')}
      description={connection ? t('company.integrations.importDialog.description', { name: connection.name }) : undefined}
      submitLabel={
        <>
          <Upload aria-hidden />
          {t('company.integrations.importDialog.submit')}
        </>
      }
      submitting={start.isPending}
      submitDisabled={!connection || !file || !key.trim()}
      error={rejection ?? companyError(t, start.error)}
      onSubmit={() => {
        if (!connection || !file) return;
        start.mutate(
          { connectionId: connection.id, kind, fileName: file.item.name, sizeBytes: file.item.size, rows: file.rows, idempotencyKey: key.trim(), dryRun, ...file.payload },
          { onSuccess: (job) => void navigate({ to: '/company/integrations/imports/$jobId', params: { jobId: job.id }, search: {} }) }
        );
      }}
    >
      {noConnection ? (
        <Notice tone='warning' title={t('company.integrations.importDialog.noConnection.title')}>
          {t('company.integrations.importDialog.noConnection.description')}
        </Notice>
      ) : null}
      {!connectionId && active.length > 1 ? (
        <Field label={t('company.integrations.importDialog.connection')} required>
          <Select value={connection?.id ?? ''} onValueChange={setSelectedConnection}>
            <SelectTrigger className='w-full sm:w-72'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {active.map((c) => (
                <SelectItem key={c.id} value={c.id}>
                  {c.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      ) : null}
      <Field label={t('company.integrations.importDialog.kind')} hint={t(`company.integrations.importDialog.kindHint.${kind}`)} required>
        <Select value={kind} disabled={!connection} onValueChange={(value) => setKind(value as IntegrationScope)}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {scopes.map((scope) => (
              <SelectItem key={scope} value={scope}>
                {t(`company.integrations.scopeOption.${scope}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <div className='grid gap-1.5'>
        <FileUpload
          label={t('company.integrations.importDialog.file')}
          accept={IMPORT_ACCEPT}
          items={file ? [file.item] : []}
          disabled={start.isPending || !connection}
          onFilesSelected={(files) => void onFiles(files)}
          onFileRejected={onRejected}
          onRemove={() => setFile(null)}
        />
        {file ? (
          <p data-slot='import-file-meta' className='type-caption text-muted-foreground'>
            {t('company.integrations.importDialog.fileMeta', { size: formatFileSize(file.item.size), count: file.rows, formattedCount: formatNumber(file.rows) })}
          </p>
        ) : null}
      </div>
      <Field label={t('company.integrations.importDialog.key')} hint={t('company.integrations.importDialog.keyHint')}>
        <Input
          value={key}
          className='font-mono'
          autoComplete='off'
          spellCheck={false}
          onChange={(e) => {
            setKey(e.target.value);
            setKeyTouched(true);
          }}
        />
      </Field>
      <SwitchField label={t('company.integrations.importDialog.dryRun')} checked={dryRun} onCheckedChange={setDryRun} />
    </FormDialog>
  );
}
