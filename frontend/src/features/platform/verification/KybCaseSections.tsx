import { CircleAlert, Info, RefreshCw, ShieldCheck, ShieldX, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCaseDocumentFile } from '@/api/company/document-files';
import { isKybCaseOpen, kybScore, kybTierOf, type KybCase, type KybDocument } from '@/api/platform';
import { DocumentChecklist } from '@/components/domain/platform/DocumentChecklist';
import { RegistryCheckCard } from '@/components/domain/platform/RegistryCheckCard';
import { RiskFactorList } from '@/components/domain/platform/RiskFactorList';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { PdfViewerDialog } from '@/components/shell/PdfViewerDialog';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { formatDate, formatDateTime, formatTime } from '@/lib/format';
import { cn } from '@/lib/utils';

import { SlaValue } from '../common/sla';

/** Default re-verification date: 12 months after the request (DLG-712, vault 37 §6). */
export function defaultReverifyDate(kybCase: KybCase): Date {
  const d = new Date(kybCase.submittedAt);
  d.setFullYear(d.getFullYear() + 1);
  return d;
}

/** Page-level alerts of SCR-712: X1 KYB_BLOCKING_FLAG, X2 IBAN_NOT_WHITELISTED_FOR_SELL, S1 registry timeout. */
export function KybCaseBanners({ kybCase }: { kybCase: KybCase }) {
  const { t } = useTranslation();
  const open = isKybCaseOpen(kybCase);
  const unavailable = kybCase.registries.filter((r) => r.state === 'Unavailable');
  const alerts: React.ReactNode[] = [];
  if (open && kybCase.blockingFlag) {
    alerts.push(
      <Alert key='blocking' tone='danger' layout='inline'>
        <CircleAlert aria-hidden />
        <AlertTitle className='line-clamp-none'>{t('admin.verification.detail.banners.blockingTitle')}</AlertTitle>
        <AlertDescription>{t('admin.verification.detail.banners.blockingDescription', { detail: kybCase.blockingFlag.detail })}</AlertDescription>
      </Alert>
    );
  }
  if (open && !kybCase.ibanWhitelisted && kybCase.requestedCapabilities.includes('SELL')) {
    alerts.push(
      <Alert key='iban' tone='danger' layout='inline'>
        <CircleAlert aria-hidden />
        <AlertTitle className='line-clamp-none'>{t('admin.verification.detail.banners.ibanTitle')}</AlertTitle>
        <AlertDescription>{t('admin.verification.detail.banners.ibanDescription')}</AlertDescription>
      </Alert>
    );
  }
  if (unavailable.length > 0) {
    alerts.push(
      <Alert key='registry' tone='warning' layout='inline'>
        <TriangleAlert aria-hidden />
        <AlertTitle className='line-clamp-none'>{t('admin.verification.detail.banners.registryTitle')}</AlertTitle>
        <AlertDescription>
          {t('admin.verification.detail.banners.registryDescription', {
            registry: unavailable.map((r) => t(`admin.verification.detail.registries.name.${r.registry}`).split(' ')[0]).join(', '),
          })}
        </AlertDescription>
      </Alert>
    );
  }
  if (!open) {
    const closed = kybCase.status as 'VERIFIED' | 'REJECTED' | 'BLOCKED';
    alerts.push(
      <Alert key='closed' tone={closed === 'VERIFIED' ? 'success' : 'neutral'} layout='inline'>
        {closed === 'VERIFIED' ? <ShieldCheck aria-hidden /> : <ShieldX aria-hidden />}
        <AlertTitle className='line-clamp-none'>
          {t(`admin.verification.detail.closed.${closed}`, {
            date: formatDateTime(kybCase.decision?.decidedAt ?? kybCase.rejection?.decidedAt),
            capabilities: kybCase.decision?.capabilities.join(' · ') ?? '',
            reverify: formatDate(kybCase.decision?.reverifyAt),
            message: kybCase.rejection?.message ?? '',
          })}
        </AlertTitle>
      </Alert>
    );
  } else if (kybCase.status === 'NEEDS_INFO' && kybCase.infoRequest) {
    alerts.push(
      <Alert key='info' tone='info' layout='inline'>
        <Info aria-hidden />
        <AlertTitle className='line-clamp-none'>
          {t('admin.verification.detail.closed.NEEDS_INFO', { date: formatDate(kybCase.infoRequest.dueAt) })}
        </AlertTitle>
      </Alert>
    );
  }
  return alerts.length ? <div className='flex flex-col gap-3'>{alerts}</div> : null;
}

/** Card "Rejestry": four RegistryCheckCards + "Sprawdź ponownie rejestry" (SCR-712.02). */
export function KybRegistriesSection({ kybCase, onRecheck, rechecking }: { kybCase: KybCase; onRecheck: () => void; rechecking: boolean }) {
  const { t } = useTranslation();
  return (
    <Section
      title={t('admin.verification.detail.registries.title')}
      actions={
        <Button variant='ghost' onClick={onRecheck} loading={rechecking} disabled={rechecking}>
          {rechecking ? null : <RefreshCw aria-hidden />}
          {t('admin.verification.detail.registries.recheck')}
        </Button>
      }
      contentClassName='pt-3 pb-5'
    >
      <div className='grid gap-4 sm:grid-cols-2 lg:grid-cols-1 xl:grid-cols-2'>
        {kybCase.registries.map((r) => (
          <RegistryCheckCard
            key={r.registry}
            className='max-w-none'
            state={rechecking && r.state === 'Unavailable' ? 'Pending' : r.state}
            registry={t(`admin.verification.detail.registries.name.${r.registry}`)}
            fields={r.fields.map((f) => ({
              label: t(`admin.verification.detail.registries.field.${f.key}`),
              value: f.value,
              mono: f.mono,
              mismatch: f.mismatch,
            }))}
            footnote={
              r.checkedAt
                ? r.state === 'Unavailable'
                  ? t('admin.verification.detail.registries.lastAttempt', { time: formatTime(r.checkedAt) })
                  : t('admin.verification.detail.registries.checkedAt', { date: formatDateTime(r.checkedAt) })
                : undefined
            }
            onRetry={onRecheck}
            retrying={rechecking}
          />
        ))}
      </div>
    </Section>
  );
}

/** Card "Dokumenty": DocumentChecklist KYB; uploaded files open in DLG-010 (SCR-712.01). */
export function KybDocumentsSection({ kybCase }: { kybCase: KybCase }) {
  const { t } = useTranslation();
  const [preview, setPreview] = React.useState<KybDocument | null>(null);
  // stored files (mime set) are fetched for the preview; each officer view is logged by users (vault 37 §10)
  const file = useCaseDocumentFile(kybCase.id, preview?.mime ? preview.id : undefined, preview?.fileName);
  return (
    <Section title={t('admin.verification.detail.documents.title')} contentClassName='pt-3 pb-5'>
      <DocumentChecklist
        type='KYB'
        className='max-w-none'
        items={kybCase.documents.map((d) => ({
          id: d.id,
          status: d.status,
          title: t(`admin.verification.detail.documents.type.${d.type}`),
          description:
            d.status === 'done' && d.fileName ? t('admin.verification.detail.documents.accepted', { file: d.fileName }) : d.note,
        }))}
        onOpen={(id) => setPreview(kybCase.documents.find((d) => d.id === id) ?? null)}
      />
      <PdfViewerDialog
        open={preview !== null}
        onOpenChange={(open) => !open && setPreview(null)}
        documentNumber={preview?.fileName ?? ''}
        documentType={preview ? t(`admin.verification.detail.documents.type.${preview.type}`) : ''}
        date={formatDate(kybCase.submittedAt)}
        src={file.src}
        loading={file.loading}
        error={file.error}
        onDownload={file.download}
      >
        {preview ? (
          <div className='flex flex-col gap-2 p-8'>
            <p className='type-heading-3'>{t(`admin.verification.detail.documents.type.${preview.type}`)}</p>
            <p className='type-body text-muted-foreground'>{kybCase.companyName}</p>
            <p className='type-mono text-muted-foreground'>{preview.fileName}</p>
          </div>
        ) : null}
      </PdfViewerDialog>
    </Section>
  );
}

export function KybRiskSection({ kybCase }: { kybCase: KybCase }) {
  const { t } = useTranslation();
  return (
    <Section title={t('admin.verification.detail.risk.title')} contentClassName='pt-3 pb-5'>
      <RiskFactorList
        type='KYB'
        className='max-w-none'
        title={t('admin.verification.detail.risk.listTitle')}
        score={kybScore(kybCase)}
        factors={kybCase.riskFactors}
      />
    </Section>
  );
}

export function KybDecisionSection({ kybCase }: { kybCase: KybCase }) {
  const { t } = useTranslation();
  const tier = kybCase.decision?.tier ?? kybTierOf(kybScore(kybCase));
  const reverify = kybCase.decision?.reverifyAt ?? defaultReverifyDate(kybCase).toISOString();
  return (
    <Section title={t('admin.verification.detail.decision.title')} contentClassName='flex flex-col gap-3 pt-3 pb-5'>
      <KeyValueList
        items={[
          { id: 'tier', label: t('admin.verification.detail.decision.proposedTier'), value: t(`admin.verification.detail.decision.tier.${tier}`) },
          { id: 'reverify', label: t('admin.verification.detail.decision.reverification'), value: formatDate(reverify) },
          {
            id: 'sla',
            label: t('admin.verification.detail.decision.sla'),
            value: <SlaValue dueAt={kybCase.slaDueAt} open={isKybCaseOpen(kybCase)} />,
          },
        ]}
      />
      <p
        className={cn(
          'type-caption flex items-start gap-2 rounded-md px-3 py-2.5',
          kybCase.ibanWhitelisted ? 'bg-muted text-muted-foreground' : 'bg-status-danger-bg text-status-danger-fg'
        )}
      >
        {kybCase.ibanWhitelisted ? <ShieldCheck aria-hidden className='mt-px size-4 shrink-0' /> : <ShieldX aria-hidden className='mt-px size-4 shrink-0' />}
        {t(kybCase.ibanWhitelisted ? 'admin.verification.detail.decision.ibanOk' : 'admin.verification.detail.decision.ibanNotOk')}
      </p>
    </Section>
  );
}
