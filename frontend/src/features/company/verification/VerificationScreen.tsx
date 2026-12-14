import { createColumnHelper } from '@tanstack/react-table';
import { Download, FilePlus2, History, Send, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { CompanyVerificationStatus } from '@/api/account';
import {
  useCompanyProfileQuery,
  useCompanyVerificationQuery,
  useSubmitVerificationMutation,
  useUploadCompanyDocumentMutation,
  type CompanyCapability,
  type CompanyDocument,
  type CompanyDocumentStatus,
  type CompanyDocumentType,
  type CompanyVerification,
} from '@/api/company';
import { downloadCompanyDocument } from '@/api/company/document-files';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { RegistryCheckCard } from '@/components/domain/platform';
import { InfoNote, Notice, type NoticeTone } from '@/components/feedback/Notice';
import {
  Field,
  FileUpload,
  formatFileSize,
  RadioCard,
  RadioCardGroup,
  type FileRejection,
  type UploadItem,
} from '@/components/forms';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatDate, formatDateTime, formatNip } from '@/lib/format';
import { DetailPage } from '@/patterns';

import { CheckRow, companyError } from '../common';

/** Figma SCR-803 · Stan S1–S6: banner tone per status. */
const BANNER_TONE: Record<CompanyVerificationStatus, NoticeTone> = {
  NOT_VERIFIED: 'warning',
  PENDING: 'info',
  VERIFIED: 'success',
  REJECTED: 'warning',
  REVERIFICATION_DUE: 'warning',
  BLOCKED: 'warning',
};


const DOC_TYPES: CompanyDocumentType[] = ['KRS_EXTRACT', 'POWER_OF_ATTORNEY', 'BANK_CONFIRMATION'];
const hasFile = (d: CompanyDocument) => d.status === 'UPLOADED' || d.status === 'ACCEPTED';
const requiredMissing = (v: CompanyVerification) => v.documents.some((d) => d.type !== 'BANK_CONFIRMATION' && !hasFile(d));

const column = createColumnHelper<CompanyDocument>();

/** SCR-803 Weryfikacja firmy (`/company/verification`, OWN): status (6), registry results, documents. */
export function VerificationScreen() {
  const { t } = useTranslation();
  const query = useCompanyVerificationQuery();
  const uploadDialog = useUrlDialog('DLG-802');
  const submitDialog = useUrlDialog('DLG-803');
  const [uploadType, setUploadType] = React.useState<CompanyDocumentType>('POWER_OF_ATTORNEY');
  const verification = query.data;

  const openUpload = React.useCallback(
    (type: CompanyDocumentType) => {
      setUploadType(type);
      uploadDialog.openDialog();
    },
    [uploadDialog]
  );

  const columns = React.useMemo<DataTableColumn<CompanyDocument>[]>(
    () => [
      column.accessor('type', {
        header: t('company.verification.documents.columns.document'),
        cell: (info) => (
          <TextCell className='whitespace-normal'>
            {t(`company.verification.documents.type.${info.getValue()}`)}
            {info.row.original.status === 'REJECTED' && info.row.original.note ? (
              <span className='block type-caption text-status-danger-fg'>{info.row.original.note}</span>
            ) : null}
          </TextCell>
        ),
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('fileName', {
        header: t('company.verification.documents.columns.file'),
        cell: (info) => {
          const doc = info.row.original;
          const text = doc.fileName ? `${doc.fileName}${doc.sizeBytes ? ` · ${formatFileSize(doc.sizeBytes)}` : ''}` : '—';
          return <TextCell title={text}>{text}</TextCell>;
        },
        enableSorting: false,
        meta: { width: '260px', mobile: 'subtitle' },
      }),
      column.accessor('status', {
        header: t('company.verification.documents.columns.status'),
        cell: (info) => <StatusChip machine='companyDocument' status={info.getValue() as CompanyDocumentStatus} />,
        enableSorting: false,
        meta: { type: 'status', width: '150px', mobile: 'trailing' },
      }),
      column.accessor('addedAt', {
        header: t('company.verification.documents.columns.added'),
        cell: (info) => <TextCell>{info.getValue() ? formatDate(info.getValue()) : '—'}</TextCell>,
        enableSorting: false,
        meta: { width: '120px' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[
              {
                label: t(hasFile(info.row.original) || info.row.original.status === 'REJECTED' ? 'company.verification.documents.replace' : 'company.verification.documents.upload'),
                icon: Upload,
                disabled: verification?.status === 'BLOCKED',
                onSelect: () => openUpload(info.row.original.type),
              },
              ...(info.row.original.mime && info.row.original.fileName
                ? [
                    {
                      label: t('company.verification.documents.download'),
                      icon: Download,
                      onSelect: () => {
                        const doc = info.row.original;
                        downloadCompanyDocument(doc.type, doc.fileName ?? 'document').catch(() =>
                          toast.error(t('company.verification.documents.downloadFailed'))
                        );
                      },
                    },
                  ]
                : []),
            ]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openUpload, t, verification?.status]
  );

  const status = verification?.status;
  // A new request makes sense before the first decision, after a rejection, for a re-verification, or when
  // the operator asked for more documents (DLG-711).
  const canSubmitStatus = status === 'NOT_VERIFIED' || status === 'REJECTED' || status === 'REVERIFICATION_DUE' || Boolean(verification?.infoRequest);
  const submitBlockedReason = !verification
    ? undefined
    : !canSubmitStatus
      ? t(`company.verification.submitDisabled.${status as 'PENDING' | 'VERIFIED' | 'BLOCKED'}`)
      : requiredMissing(verification)
        ? t('company.verification.submitDisabled.documents')
        : undefined;

  const header = {
    title: t('company.verification.title'),
    subtitle: t('company.verification.subtitle'),
    status: status ? <StatusChip machine='kyb' status={status} size='md' /> : undefined,
    actions: (
      <>
        <Button variant='outline' disabled={!verification || status === 'BLOCKED'} onClick={() => openUpload(firstMissing(verification))}>
          <FilePlus2 aria-hidden />
          {t('company.verification.addDocument')}
        </Button>
        <Button disabled={!verification || Boolean(submitBlockedReason)} title={submitBlockedReason} aria-describedby={submitBlockedReason ? 'verification-submit-reason' : undefined} onClick={submitDialog.openDialog}>
          <Send aria-hidden />
          {t('company.verification.submit')}
        </Button>
      </>
    ),
  };

  if (query.isError || !verification || !status) {
    return (
      <DetailPage
        header={header}
        state={query.isError ? { type: 'error', title: t('company.verification.loadError'), onRetry: () => void query.refetch() } : { type: 'loading' }}
      >
        {null}
      </DetailPage>
    );
  }

  const bannerValues = {
    date:
      status === 'PENDING'
        ? formatDate(verification.submittedAt)
        : status === 'VERIFIED'
          ? formatDate(verification.validUntil)
          : formatDate(verification.reverificationDueAt),
    reason: verification.rejectionReason ?? '',
  };

  return (
    <>
      <DetailPage
        header={header}
        above={
          <div className='flex flex-col gap-3'>
            <div data-verification-status={status}>
              <Notice tone={BANNER_TONE[status]} layout='banner' title={t(`company.verification.banner.${status}.title`)}>
                {t(`company.verification.banner.${status}.text`, bannerValues)}
              </Notice>
            </div>
            {verification.infoRequest ? (
              <Notice tone='warning' title={t('company.verification.banner.NEEDS_INFO.title', { date: formatDate(verification.infoRequest.dueAt) })}>
                {verification.infoRequest.message}
              </Notice>
            ) : null}
            {submitBlockedReason && canSubmitStatus ? (
              <p id='verification-submit-reason' className='type-caption text-muted-foreground'>
                {submitBlockedReason}
              </p>
            ) : null}
          </div>
        }
        below={<InfoNote icon={History}>{t('company.verification.footnote')}</InfoNote>}
      >
        <ul aria-label={t('company.verification.registriesLabel')} className='grid grid-cols-1 gap-4 md:grid-cols-2'>
          {verification.registries.map((r) => (
            <li key={r.registry} className='flex min-w-0'>
              <RegistryCheckCard
                className='max-w-none'
                state={r.state}
                registry={t(`company.verification.registry.${r.registry}`)}
                fields={[
                  { label: t('company.verification.registry.status'), value: r.status },
                  { label: t(`company.verification.registry.field.${r.fieldKey}`), value: r.value, mono: r.mono },
                ]}
                footnote={t('company.verification.registry.checked', { date: formatDateTime(r.checkedAt) })}
              />
            </li>
          ))}
        </ul>
        <Section title={t('company.verification.documents.title')} description={t('company.verification.documents.description')}>
          <DataTable
            label={t('company.verification.documents.tableLabel')}
            columns={columns}
            data={verification.documents}
            getRowId={(row) => row.type}
          />
        </Section>
      </DetailPage>
      <UploadDocumentDialog open={uploadDialog.open} onOpenChange={uploadDialog.onOpenChange} initialType={uploadType} />
      <SubmitVerificationDialog open={submitDialog.open} onOpenChange={submitDialog.onOpenChange} verification={verification} />
    </>
  );
}

function firstMissing(verification: CompanyVerification | undefined): CompanyDocumentType {
  const doc = verification?.documents.find((d) => d.status === 'MISSING' || d.status === 'REJECTED') ?? verification?.documents.find((d) => d.status === 'OPTIONAL');
  return doc?.type ?? 'POWER_OF_ATTORNEY';
}

/** DLG-802 Dodaj dokument — type + file (PDF/JPG/PNG ≤ 10 MB) with upload progress. */
function UploadDocumentDialog({ open, onOpenChange, initialType }: { open: boolean; onOpenChange: (open: boolean) => void; initialType: CompanyDocumentType }) {
  const { t } = useTranslation();
  const upload = useUploadCompanyDocumentMutation();
  const [type, setType] = React.useState<CompanyDocumentType>(initialType);
  const [item, setItem] = React.useState<UploadItem | null>(null);
  const [file, setFile] = React.useState<File | null>(null);
  const [rejection, setRejection] = React.useState<OperationError | null>(null);
  const { reset } = upload;

  React.useEffect(() => {
    if (open) {
      setType(initialType);
      setItem(null);
      setFile(null);
      setRejection(null);
      reset();
    }
  }, [open, initialType, reset]);

  // Local read progress of the selected file; the bytes are sent as multipart on submit.
  React.useEffect(() => {
    if (item?.status !== 'uploading') return;
    const timer = window.setTimeout(() => {
      setItem((prev) => {
        if (!prev || prev.status !== 'uploading') return prev;
        const progress = Math.min(100, (prev.progress ?? 0) + 17);
        return progress >= 100 ? { ...prev, progress: 100, status: 'done' } : { ...prev, progress };
      });
    }, 160);
    return () => window.clearTimeout(timer);
  }, [item]);

  const onRejected = (_file: File, reason: FileRejection) => {
    setItem(null);
    setFile(null);
    setRejection(
      reason.code === 'too-large'
        ? { title: t('company.verification.uploadDialog.tooLarge.title'), description: t('company.verification.uploadDialog.tooLarge.description', { size: reason.size }) }
        : { title: t('company.verification.uploadDialog.badType.title'), description: t('company.verification.uploadDialog.badType.description') }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.verification.uploadDialog.title')}
      description={t('company.verification.uploadDialog.description')}
      submitLabel={
        <>
          <Upload aria-hidden />
          {t('company.verification.uploadDialog.submit')}
        </>
      }
      submitting={upload.isPending}
      submitDisabled={!item || item.status !== 'done'}
      error={rejection ?? companyError(t, upload.error)}
      onSubmit={() => {
        if (!item || item.status !== 'done' || !file) return;
        upload.mutate(
          { type, file },
          {
            onSuccess: () => {
              toast.success(t('company.verification.uploadDialog.uploaded'));
              onOpenChange(false);
            },
          }
        );
      }}
    >
      <Field label={t('company.verification.uploadDialog.type')} required>
        <Select value={type} onValueChange={(value) => setType(value as CompanyDocumentType)}>
          <SelectTrigger className='w-full sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {DOC_TYPES.map((docType) => (
              <SelectItem key={docType} value={docType}>
                {t(`company.verification.documents.type.${docType}${docType === 'POWER_OF_ATTORNEY' ? '_short' : ''}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <FileUpload
        label={t('company.verification.uploadDialog.file')}
        items={item ? [item] : []}
        disabled={upload.isPending}
        onFilesSelected={(files) => {
          const selected = files[0];
          if (!selected) return;
          setRejection(null);
          setFile(selected);
          setItem({ id: `${selected.name}-${selected.size}`, name: selected.name, size: selected.size, status: 'uploading', progress: 0 });
        }}
        onFileRejected={onRejected}
        onCancel={() => {
          setItem(null);
          setFile(null);
        }}
        onRemove={() => {
          setItem(null);
          setFile(null);
        }}
      />
    </FormDialog>
  );
}

type MarketChoice = 'BUY' | 'BUY_SELL';

/** «Kupujemy na rynku» / «Kupujemy i sprzedajemy na rynku» (SELL never without BUY, as at registration). */
const MARKET_CHOICES: Record<MarketChoice, CompanyCapability[]> = { BUY: ['BUY'], BUY_SELL: ['BUY', 'SELL'] };

/**
 * DLG-803 Wyślij do weryfikacji — summary + consent; creates / refreshes the KYB case of the operator. A company
 * without requested capabilities (warehouse-only registration that later switched MARKET on) chooses them here.
 */
export function SubmitVerificationDialog({ open, onOpenChange, verification }: { open: boolean; onOpenChange: (open: boolean) => void; verification: CompanyVerification }) {
  const { t } = useTranslation();
  const profile = useCompanyProfileQuery().data;
  const submit = useSubmitVerificationMutation();
  const [consent, setConsent] = React.useState(false);
  /** WS-0: a company registered warehouse-only has no requested BUY/SELL — it chooses them here. */
  const mustChoose = verification.requestedCapabilities?.length === 0;
  const [choice, setChoice] = React.useState<MarketChoice | ''>('');
  const { reset } = submit;

  React.useEffect(() => {
    if (open) {
      setConsent(false);
      setChoice('');
      reset();
    }
  }, [open, reset]);
  const chosen: CompanyCapability[] | undefined = mustChoose && choice ? MARKET_CHOICES[choice] : undefined;
  const shownCapabilities = chosen ?? verification.requestedCapabilities ?? profile?.capabilities ?? [];

  const uploaded = verification.documents.filter(hasFile).length;
  const registriesOk = verification.registries.every((r) => r.state === 'OK');

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.verification.submitDialog.title')}
      description={t('company.verification.submitDialog.description')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('company.verification.submitDialog.submit')}
        </>
      }
      submitting={submit.isPending}
      submitDisabled={!consent || !profile || (mustChoose && !chosen)}
      error={companyError(t, submit.error)}
      onSubmit={() =>
        submit.mutate(chosen ? { capabilities: chosen } : undefined, {
          onSuccess: () => {
            toast.success(t('company.verification.submitDialog.sent'));
            onOpenChange(false);
          },
        })
      }
    >
      <KeyValueList
        items={[
          { id: 'company', label: t('company.verification.submitDialog.company'), value: profile?.name ?? '—' },
          { id: 'nip', label: t('company.verification.submitDialog.nip'), value: profile ? formatNip(profile.nip) : '—', mono: true },
          {
            id: 'registries',
            label: t('company.verification.submitDialog.registries'),
            value: t(registriesOk ? 'company.verification.submitDialog.registriesOk' : 'company.verification.submitDialog.registriesIssue'),
          },
          { id: 'documents', label: t('company.verification.submitDialog.documents'), value: t('company.verification.submitDialog.documentsCount', { count: uploaded }) },
          {
            id: 'capabilities',
            label: t('company.verification.submitDialog.capabilities'),
            value: shownCapabilities.map((c) => t(`company.verification.submitDialog.capability.${c}`)).join(', ') || '—',
          },
        ]}
      />
      {mustChoose ? (
        <fieldset className='grid gap-2' data-testid='verification-market-choice'>
          <legend className='type-body-strong mb-2 text-foreground'>{t('company.verification.submitDialog.marketChoice.legend')}</legend>
          <RadioCardGroup value={choice} onValueChange={(value) => setChoice(value as MarketChoice)}>
            <RadioCard
              value='BUY'
              title={t('company.verification.submitDialog.marketChoice.BUY.title')}
              description={t('company.verification.submitDialog.marketChoice.BUY.description')}
            />
            <RadioCard
              value='BUY_SELL'
              title={t('company.verification.submitDialog.marketChoice.BUY_SELL.title')}
              description={t('company.verification.submitDialog.marketChoice.BUY_SELL.description')}
            />
          </RadioCardGroup>
        </fieldset>
      ) : null}
      <CheckRow checked={consent} onCheckedChange={setConsent} label={t('company.verification.submitDialog.consent')} />
    </FormDialog>
  );
}
