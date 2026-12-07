import { Lock, ShieldCheck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type {
  ExemptionKind,
  InvoiceSettingsView,
  KsefConnectionResult,
  KsefSettingsView,
  PaymentMethod,
} from '@/api/billing/direct-invoices-types';
import { useInvoiceSettings, useSaveInvoiceSettings } from '@/api/billing/invoice-settings';
import { useKsefSettings, useSaveKsefSettings, useTestKsefConnection } from '@/api/billing/ksef';
import { isApiError } from '@/api/http';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { SwitchField } from '@/components/forms';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { useCan } from '@/lib/access';
import { formatDateTime } from '@/lib/format';
import { StateFrame } from '@/patterns';
import { SettingsPage } from '@/patterns/SettingsPage';

import { ksefProblemText, paymentMethodLabel, useInvoiceError } from '../../trade/invoices/invoice-labels';

const METHODS: PaymentMethod[] = ['PRZELEW', 'GOTOWKA', 'KARTA'];
const KINDS: ExemptionKind[] = ['USTAWA', 'DYREKTYWA', 'INNA'];
const NONE = 'NONE';
export const EXEMPTION_TEXT_MAX = 256;

const isConflict = (error: unknown) => isApiError(error) && error.status === 409 && error.code === 'CONCURRENT_UPDATE';

export interface ExemptionErrors {
  kind?: 'kindRequired';
  text?: 'textRequired' | 'textTooLong';
}

/** The kind and the text of the exemption basis come together; the text has at most 256 characters. */
export function exemptionErrors(kind: string, text: string): ExemptionErrors {
  const trimmed = text.trim();
  const errors: ExemptionErrors = {};
  if (kind !== NONE && !trimmed) errors.text = 'textRequired';
  if (kind === NONE && trimmed) errors.kind = 'kindRequired';
  if (trimmed.length > EXEMPTION_TEXT_MAX) errors.text = 'textTooLong';
  return errors;
}

// ---------------------------------------------------------------- invoice settings

function InvoiceSettingsForm({ view, canEdit, onConflict, onSaved }: { view: InvoiceSettingsView; canEdit: boolean; onConflict: () => void; onSaved: () => void }) {
  const { t } = useTranslation();
  const save = useSaveInvoiceSettings();
  const toError = useInvoiceError();
  const [method, setMethod] = React.useState<string>(view.defaultPaymentMethod ?? 'PRZELEW');
  const [kind, setKind] = React.useState<string>(view.exemptionBasisKind ?? NONE);
  const [text, setText] = React.useState(view.exemptionBasisText ?? '');
  const [submitted, setSubmitted] = React.useState(false);
  const errors = exemptionErrors(kind, text);

  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitted(true);
    if (errors.kind || errors.text) return;
    save.mutate(
      {
        defaultPaymentMethod: method as PaymentMethod,
        exemptionBasisKind: kind === NONE ? null : (kind as ExemptionKind),
        exemptionBasisText: kind === NONE ? null : text.trim(),
        version: view.version,
      },
      {
        onSuccess: () => {
          onSaved();
          toast.success(t('company.invoicing.invoice.saved'));
        },
        onError: error => {
          if (isConflict(error)) onConflict();
        },
      }
    );
  };

  return (
    <form noValidate onSubmit={submit} aria-label={t('company.invoicing.invoice.title')} data-testid='invoice-settings-form'>
      <Section
        title={t('company.invoicing.invoice.title')}
        description={t('company.invoicing.invoice.description')}
        footer={
          canEdit ? (
            <Button type='submit' loading={save.isPending}>
              {t('company.invoicing.invoice.save')}
            </Button>
          ) : undefined
        }
      >
        <div className='grid gap-4 sm:grid-cols-2'>
          {!canEdit ? (
            <div className='sm:col-span-2'>
              <InfoNote icon={Lock}>{t('company.invoicing.invoice.readOnly')}</InfoNote>
            </div>
          ) : null}
          {save.error && !isConflict(save.error) ? (
            <div className='sm:col-span-2'>
              <Notice tone='danger' layout='inline' title={toError(save.error).title} role='alert'>
                {toError(save.error).description}
              </Notice>
            </div>
          ) : null}
          <Field label={t('company.invoicing.invoice.paymentMethod')}>
            <Select value={method} onValueChange={setMethod} disabled={!canEdit}>
              <SelectTrigger className='w-full' aria-label={t('company.invoicing.invoice.paymentMethod')}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {METHODS.map(m => (
                  <SelectItem key={m} value={m}>
                    {paymentMethodLabel(t, m)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('company.invoicing.invoice.bankAccount')}>
            <Input
              readOnly
              value={view.bankAccount ?? ''}
              placeholder={t('company.invoicing.invoice.noBankAccount')}
              aria-label={t('company.invoicing.invoice.bankAccount')}
              className='type-mono'
            />
          </Field>
          <Field
            label={t('company.invoicing.invoice.exemptionKind')}
            error={submitted && errors.kind ? t(`company.invoicing.invoice.errors.${errors.kind}`) : undefined}
          >
            <Select value={kind} onValueChange={setKind} disabled={!canEdit}>
              <SelectTrigger className='w-full' aria-label={t('company.invoicing.invoice.exemptionKind')}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value={NONE}>{t('company.invoicing.invoice.exemptionNone')}</SelectItem>
                {KINDS.map(k => (
                  <SelectItem key={k} value={k}>
                    {t(`company.invoicing.invoice.exemptionKinds.${k}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field
            label={t('company.invoicing.invoice.exemptionText')}
            hint={t('company.invoicing.invoice.exemptionHint')}
            error={submitted && errors.text ? t(`company.invoicing.invoice.errors.${errors.text}`) : undefined}
          >
            <Input
              value={text}
              onChange={e => setText(e.target.value)}
              readOnly={!canEdit}
              aria-label={t('company.invoicing.invoice.exemptionText')}
              aria-invalid={Boolean(submitted && errors.text)}
            />
          </Field>
        </div>
      </Section>
    </form>
  );
}

// ---------------------------------------------------------------- KSeF

function ConnectionResult({ result }: { result: KsefConnectionResult }) {
  const { t } = useTranslation();
  return (
    <div role='status' data-testid='ksef-test-result' data-ok={result.ok}>
      <Notice
        tone={result.ok ? 'success' : 'danger'}
        layout='inline'
        title={result.ok ? t('company.invoicing.ksef.resultOk') : t('company.invoicing.ksef.resultFail')}
      >
        {result.ok ? null : <p>{ksefProblemText(t, result.code)}</p>}
        <p className='type-caption'>{t('company.invoicing.ksef.checkedAt', { when: formatDateTime(result.checkedAt) })}</p>
      </Notice>
    </div>
  );
}

function KsefForm({ view, canManage, onConflict, onSaved }: { view: KsefSettingsView; canManage: boolean; onConflict: () => void; onSaved: () => void }) {
  const { t } = useTranslation();
  const save = useSaveKsefSettings();
  const test = useTestKsefConnection();
  const toError = useInvoiceError();
  const [enabled, setEnabled] = React.useState(view.enabled);
  const [sendWithoutNip, setSendWithoutNip] = React.useState(view.sendWithoutNip);
  const [contextNip, setContextNip] = React.useState(view.contextNip ?? view.companyNip ?? '');
  const [acknowledged, setAcknowledged] = React.useState(false);
  const [submitted, setSubmitted] = React.useState(false);

  const enabling = enabled && !view.enabled;
  const deploymentOff = view.mode === 'off';
  const dirty =
    enabled !== view.enabled || sendWithoutNip !== view.sendWithoutNip || contextNip.trim() !== (view.contextNip ?? view.companyNip ?? '');
  const ackError = submitted && enabling && !acknowledged;

  const submit = (event: React.FormEvent) => {
    event.preventDefault();
    setSubmitted(true);
    if (enabling && !acknowledged) return;
    const nip = contextNip.trim();
    save.mutate(
      {
        enabled,
        sendWithoutNip,
        // sent only when changed: a blank value would reset the context to the company NIP
        ...(nip !== (view.contextNip ?? view.companyNip ?? '') ? { contextNip: nip } : {}),
        ...(enabling ? { acknowledgeSharedEnvironment: true } : {}),
        version: view.version,
      },
      {
        onSuccess: () => {
          onSaved();
          toast.success(t('company.invoicing.ksef.saved'));
        },
        onError: error => {
          if (isConflict(error)) onConflict();
        },
      }
    );
  };

  const fresh = test.data;
  const last =
    !fresh && view.lastCheckAt
      ? ({ ok: view.lastCheckOk === true, code: view.lastCheckOk ? 'OK' : 'KSEF_CHECK_FAILED', message: view.lastCheckMessage, checkedAt: view.lastCheckAt } satisfies KsefConnectionResult)
      : null;

  return (
    <form noValidate onSubmit={submit} aria-label={t('company.invoicing.ksef.title')} data-testid='ksef-settings-form'>
      <Section
        title={t('company.invoicing.ksef.title')}
        description={t('company.invoicing.ksef.description')}
        footer={
          canManage ? (
            <>
              <Button
                type='button'
                variant='outline'
                loading={test.isPending}
                disabled={!view.enabled || dirty || deploymentOff}
                onClick={() => test.mutate()}
              >
                <ShieldCheck aria-hidden />
                {t('company.invoicing.ksef.test')}
              </Button>
              <Button type='submit' loading={save.isPending} disabled={!dirty}>
                {t('company.invoicing.ksef.save')}
              </Button>
            </>
          ) : undefined
        }
      >
        <div className='flex flex-col gap-4'>
          {!canManage ? <InfoNote icon={Lock}>{t('company.invoicing.ksef.readOnly')}</InfoNote> : null}
          {deploymentOff ? (
            <Notice tone='warning' layout='inline' title={t('company.invoicing.ksef.modeOff', { mode: view.mode })} />
          ) : null}
          {save.error && !isConflict(save.error) ? (
            <Notice tone='danger' layout='inline' title={toError(save.error).title} role='alert'>
              {toError(save.error).description}
            </Notice>
          ) : null}
          {test.error ? (
            <Notice tone='danger' layout='inline' title={toError(test.error).title} role='alert'>
              {toError(test.error).description}
            </Notice>
          ) : null}

          <SwitchField
            label={t('company.invoicing.ksef.enable')}
            description={t('company.invoicing.ksef.enableHint')}
            checked={enabled}
            onCheckedChange={setEnabled}
            disabled={!canManage || deploymentOff}
          />

          <div className='grid gap-4 sm:grid-cols-2'>
            <Field label={t('company.invoicing.ksef.environment')}>
              <Input
                readOnly
                value={view.environment}
                aria-label={t('company.invoicing.ksef.environment')}
                data-testid='ksef-environment'
                className='type-mono'
              />
            </Field>
            <Field
              label={t('company.invoicing.ksef.contextNip')}
              hint={t('company.invoicing.ksef.contextNipHint', { nip: view.companyNip ?? '—' })}
            >
              <Input
                value={contextNip}
                onChange={e => setContextNip(e.target.value)}
                readOnly={!canManage}
                inputMode='numeric'
                aria-label={t('company.invoicing.ksef.contextNip')}
                className='type-mono'
              />
            </Field>
          </div>

          <SwitchField
            label={t('company.invoicing.ksef.sendWithoutNip')}
            description={t('company.invoicing.ksef.sendWithoutNipHint')}
            checked={sendWithoutNip}
            onCheckedChange={setSendWithoutNip}
            disabled={!canManage}
          />

          <Notice tone='warning' layout='inline' title={t('company.invoicing.ksef.sharedWarning')} data-testid='ksef-shared-warning' />
          {enabling ? (
            <div className='flex flex-col gap-1'>
              <label className='flex items-start gap-2 type-body'>
                <Checkbox
                  checked={acknowledged}
                  onCheckedChange={v => setAcknowledged(v === true)}
                  aria-label={t('company.invoicing.ksef.acknowledge')}
                  aria-invalid={ackError}
                  className='mt-0.5'
                />
                {t('company.invoicing.ksef.acknowledge')}
              </label>
              {ackError ? (
                <p role='alert' className='type-caption text-destructive'>
                  {t('company.invoicing.ksef.acknowledgeRequired')}
                </p>
              ) : null}
            </div>
          ) : null}

          <dl className='grid gap-x-6 gap-y-2 sm:grid-cols-[auto_1fr]' data-testid='ksef-certificate'>
            <dt className='type-caption text-muted-foreground'>{t('company.invoicing.ksef.certificate')}</dt>
            <dd className='type-body'>
              {view.certificateFingerprint ? (
                <>
                  <span className='type-caption text-muted-foreground'>{t('company.invoicing.ksef.fingerprint')}: </span>
                  <span className='type-mono break-all' data-testid='ksef-fingerprint'>
                    {view.certificateFingerprint}
                  </span>
                  {view.certificateValidTo ? (
                    <span className='block'>
                      <span className='type-caption text-muted-foreground'>{t('company.invoicing.ksef.validTo')}: </span>
                      {formatDateTime(view.certificateValidTo)}
                    </span>
                  ) : null}
                </>
              ) : (
                <span className='text-muted-foreground'>{t('company.invoicing.ksef.noCertificate')}</span>
              )}
            </dd>
          </dl>

          {fresh ? <ConnectionResult result={fresh} /> : last ? <ConnectionResult result={last} /> : null}
        </div>
      </Section>
    </form>
  );
}

/** SCR-814 Fakturowanie i KSeF (`/company/invoicing`): OWN and CFN; the KSeF part is editable by OWN only. */
export function InvoicingSettingsScreen() {
  const { t } = useTranslation();
  const canEditInvoices = useCan('invoice.settings');
  const canManageKsef = useCan('ksef.manage');
  const invoiceQuery = useInvoiceSettings();
  const ksefQuery = useKsefSettings();
  const [conflict, setConflict] = React.useState(false);
  const header = { title: t('company.invoicing.title'), subtitle: t('company.invoicing.subtitle') };

  const reload = React.useCallback(() => {
    setConflict(true);
    void invoiceQuery.refetch();
    void ksefQuery.refetch();
  }, [invoiceQuery, ksefQuery]);

  const invoiceView = invoiceQuery.data;
  const ksefView = ksefQuery.data;
  if (invoiceQuery.isError || ksefQuery.isError || !invoiceView || !ksefView) {
    const failed = invoiceQuery.isError || ksefQuery.isError;
    return (
      <SettingsPage header={header}>
        <StateFrame
          type={failed ? 'error' : 'loading'}
          title={failed ? t('company.invoicing.loadError') : undefined}
          onRetry={() => {
            void invoiceQuery.refetch();
            void ksefQuery.refetch();
          }}
        />
      </SettingsPage>
    );
  }

  return (
    <SettingsPage header={header}>
      {conflict ? (
        <Notice tone='warning' layout='banner' title={t('company.invoicing.conflict')} role='alert' data-testid='conflict-notice' />
      ) : null}
      <InvoiceSettingsForm
        key={`invoice-${invoiceView.version}`}
        view={invoiceView}
        canEdit={canEditInvoices}
        onConflict={reload}
        onSaved={() => setConflict(false)}
      />
      <KsefForm
        key={`ksef-${ksefView.version}`}
        view={ksefView}
        canManage={canManageKsef}
        onConflict={reload}
        onSaved={() => setConflict(false)}
      />
    </SettingsPage>
  );
}
