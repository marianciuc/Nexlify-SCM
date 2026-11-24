import { zodResolver } from '@hookform/resolvers/zod';
import { CircleAlert, Info } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import {
  kybScore,
  kybTierOf,
  useApproveKybMutation,
  useRejectKybMutation,
  useRequestKybInfoMutation,
  type KybCase,
  type KybDocument,
  type KybRejectReason,
  type KybRiskTier,
} from '@/api/platform';
import { FormField, FormFieldCheckbox, FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { DatePicker } from '@/components/forms/DatePicker';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Form } from '@/components/ui/form';
import { formatDate, formatIban, formatNip } from '@/lib/format';

import { operationError } from '../common/errors';

import { defaultReverifyDate } from './KybCaseSections';

interface KybDialogProps {
  kybCase: KybCase;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** After a successful decision (84: → SCR-711). */
  onDone: () => void;
}

const TIERS: KybRiskTier[] = ['LOW', 'MEDIUM', 'HIGH'];
const TIER_LEVEL = { LOW: 'Good', MEDIUM: 'Mid', HIGH: 'Bad' } as const;
const NOTE_MAX = 500;

// ------------------------------------------------------------------------------------- DLG-712 approve

/** DLG-712 Zatwierdź firmę: BUY / SELL (SELL blocked without a white-listed IBAN), tier, re-verification, note. */
export function ApproveCompanyDialog({ kybCase, open, onOpenChange, onDone }: KybDialogProps) {
  const { t } = useTranslation();
  const approve = useApproveKybMutation();
  const score = kybScore(kybCase);
  const sellBlocked = !kybCase.ibanWhitelisted;

  const schema = React.useMemo(
    () =>
      z
        .object({
          buy: z.boolean(),
          sell: z.boolean(),
          tier: z.enum(['LOW', 'MEDIUM', 'HIGH']),
          reverifyAt: z.date({ required_error: t('admin.verification.approve.reverifyRequired') }),
          note: z.string().max(NOTE_MAX),
        })
        .refine((v) => v.buy || v.sell, { path: ['sell'], message: t('admin.verification.approve.capabilitiesRequired') })
        .refine((v) => v.tier === 'LOW' || v.note.trim().length > 0, { path: ['note'], message: t('admin.verification.approve.noteRequired') }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({
      buy: kybCase.requestedCapabilities.includes('BUY'),
      sell: kybCase.requestedCapabilities.includes('SELL') && !sellBlocked,
      tier: kybTierOf(score),
      reverifyAt: defaultReverifyDate(kybCase),
      note: kybTierOf(score) === 'LOW' ? t('admin.verification.approve.notePlaceholder') : '',
    }),
    [kybCase, score, sellBlocked, t]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });
  const tier = useWatch({ control: form.control, name: 'tier' });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      approve.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await approve.mutateAsync({
        caseId: kybCase.id,
        capabilities: [...(values.buy ? (['BUY'] as const) : []), ...(values.sell ? (['SELL'] as const) : [])],
        tier: values.tier,
        reverifyAt: values.reverifyAt.toISOString().slice(0, 10),
        note: values.note.trim() || undefined,
      });
      toast.success(t('admin.verification.detail.toasts.approved'), { description: kybCase.companyName });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.verification.approve.title', { name: kybCase.shortName })}
      description={t('admin.verification.approve.description')}
      submitLabel={t('admin.verification.approve.submit')}
      onSubmit={submit}
      submitting={approve.isPending}
      error={operationError(t, approve.error, 'admin.verification')}
    >
      <Form {...form}>
        {sellBlocked && kybCase.requestedCapabilities.includes('SELL') ? (
          <Alert tone='danger' layout='inline'>
            <CircleAlert aria-hidden />
            <AlertTitle className='line-clamp-none'>{t('admin.verification.approve.sellBlockedTitle')}</AlertTitle>
            <AlertDescription>{t('admin.verification.approve.sellBlockedDescription')}</AlertDescription>
          </Alert>
        ) : null}
        <fieldset className='grid gap-4'>
          <legend className='sr-only'>{t('admin.verification.approve.capabilities')}</legend>
          <FormFieldCheckbox control={form.control} name='buy' label={t('admin.verification.approve.buy')} />
          <FormFieldCheckbox control={form.control} name='sell' label={t('admin.verification.approve.sell')} disabled={sellBlocked} />
        </fieldset>
        <div className='grid gap-4 sm:grid-cols-2'>
          <FormFieldSelect
            control={form.control}
            name='tier'
            label={t('admin.verification.approve.tier')}
            options={TIERS.map((value) => ({
              value,
              label:
                value === kybTierOf(score)
                  ? t('admin.verification.approve.tierOption', { tier: t(`tier.kyb.${TIER_LEVEL[value]}`), score })
                  : t(`tier.kyb.${TIER_LEVEL[value]}`),
            }))}
          />
          <FormField
            control={form.control}
            name='reverifyAt'
            label={t('admin.verification.approve.reverify')}
            render={({ field }) => (
              <DatePicker mode='single' value={field.value} onChange={field.onChange} disabledDays={{ before: new Date() }} />
            )}
          />
        </div>
        <FormFieldTextarea
          control={form.control}
          name='note'
          label={tier === 'LOW' ? t('admin.verification.approve.note') : t('admin.verification.approve.noteRequiredLabel')}
          required={tier !== 'LOW'}
          placeholder={t('admin.verification.approve.notePlaceholder')}
          maxLength={NOTE_MAX}
          showCount
        />
      </Form>
    </FormDialog>
  );
}

// -------------------------------------------------------------------------------- DLG-711 request info

const REQUESTABLE: KybDocument['type'][] = ['POWER_OF_ATTORNEY', 'KRS_EXTRACT', 'BANK_CONFIRMATION'];
const DUE_DAYS = [3, 7, 14] as const;

/** DLG-711 Poproś o uzupełnienie: document checklist, message, deadline; the case goes to "Uzupełnienie". */
export function RequestInfoDialog({ kybCase, open, onOpenChange, onDone }: KybDialogProps) {
  const { t } = useTranslation();
  const request = useRequestKybInfoMutation();
  const schema = React.useMemo(
    () =>
      z
        .object({
          POWER_OF_ATTORNEY: z.boolean(),
          KRS_EXTRACT: z.boolean(),
          BANK_CONFIRMATION: z.boolean(),
          message: z.string().trim().min(1, t('admin.verification.requestInfo.messageRequired')).max(NOTE_MAX),
          due: z.enum(['3', '7', '14']),
        })
        .refine((v) => REQUESTABLE.some((d) => v[d as keyof typeof v]), {
          path: ['BANK_CONFIRMATION'],
          message: t('admin.verification.requestInfo.documentsRequired'),
        }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => {
    const pending = (type: KybDocument['type']) => kybCase.documents.some((d) => d.type === type && d.status !== 'done');
    const ibanShort = formatIban(kybCase.iban).split(' ');
    return {
      POWER_OF_ATTORNEY: pending('POWER_OF_ATTORNEY'),
      KRS_EXTRACT: pending('KRS_EXTRACT'),
      BANK_CONFIRMATION: pending('BANK_CONFIRMATION'),
      message: t('admin.verification.requestInfo.messageDefault', {
        representatives: kybCase.representatives.join(', '),
        iban: `${ibanShort.slice(0, 3).join(' ')} … ${ibanShort[ibanShort.length - 1]}`,
      }),
      due: '7',
    };
  }, [kybCase, t]);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      request.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await request.mutateAsync({
        caseId: kybCase.id,
        documents: REQUESTABLE.filter((d) => values[d as keyof Values]),
        message: values.message.trim(),
        dueInDays: Number(values.due),
      });
      toast.success(t('admin.verification.detail.toasts.infoRequested'), { description: kybCase.companyName });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  const dueDate = (days: number) => formatDate(new Date(Date.now() + days * 24 * 3600 * 1000));

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.verification.requestInfo.title')}
      description={t('admin.verification.requestInfo.description', { company: kybCase.companyName })}
      submitLabel={t('admin.verification.requestInfo.submit')}
      onSubmit={submit}
      submitting={request.isPending}
      error={operationError(t, request.error, 'admin.verification')}
    >
      <Form {...form}>
        <fieldset className='grid gap-4'>
          <legend className='sr-only'>{t('admin.verification.requestInfo.documents')}</legend>
          {REQUESTABLE.map((doc) => (
            <FormFieldCheckbox
              key={doc}
              control={form.control}
              name={doc as 'POWER_OF_ATTORNEY'}
              label={t(`admin.verification.requestInfo.document.${doc}`)}
            />
          ))}
        </fieldset>
        <FormFieldTextarea
          control={form.control}
          name='message'
          label={t('admin.verification.requestInfo.message')}
          required
          maxLength={NOTE_MAX}
          showCount
        />
        <FormFieldSelect
          control={form.control}
          name='due'
          label={t('admin.verification.requestInfo.due')}
          className='sm:w-[248px]'
          options={DUE_DAYS.map((days) => ({
            value: String(days),
            label: t('admin.verification.requestInfo.dueOption', { count: days, date: dueDate(days) }),
          }))}
        />
      </Form>
    </FormDialog>
  );
}

// -------------------------------------------------------------------------------------- DLG-713 reject

const REJECT_REASONS: KybRejectReason[] = ['KRS_MISMATCH', 'REGISTRY_INACTIVE', 'DOCUMENTS_INVALID', 'FRAUD_SUSPECTED', 'OTHER'];

/** DLG-713 Odrzuć wniosek: reason + message for the company (destructive). */
export function RejectCaseDialog({ kybCase, open, onOpenChange, onDone }: KybDialogProps) {
  const { t } = useTranslation();
  const reject = useRejectKybMutation();
  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(['KRS_MISMATCH', 'REGISTRY_INACTIVE', 'DOCUMENTS_INVALID', 'FRAUD_SUSPECTED', 'OTHER'], {
          errorMap: () => ({ message: t('admin.verification.reject.reasonRequired') }),
        }),
        message: z.string().trim().min(1, t('admin.verification.reject.messageRequired')).max(NOTE_MAX),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({ reason: 'KRS_MISMATCH', message: t('admin.verification.reject.messageDefault') }),
    [t]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      reject.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await reject.mutateAsync({ caseId: kybCase.id, reason: values.reason, message: values.message.trim() });
      toast.success(t('admin.verification.detail.toasts.rejected'), { description: kybCase.companyName });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.verification.reject.title')}
      description={t('admin.verification.reject.description', { company: kybCase.companyName, nip: formatNip(kybCase.nip) })}
      submitLabel={t('admin.verification.reject.submit')}
      destructive
      onSubmit={submit}
      submitting={reject.isPending}
      error={operationError(t, reject.error, 'admin.verification')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          label={t('admin.verification.reject.reason')}
          required
          className='sm:w-[248px]'
          placeholder={t('admin.verification.reject.reasonPlaceholder')}
          options={REJECT_REASONS.map((value) => ({ value, label: t(`admin.verification.reject.reasons.${value}`) }))}
        />
        <FormFieldTextarea
          control={form.control}
          name='message'
          label={t('admin.verification.reject.message')}
          required
          maxLength={NOTE_MAX}
          showCount
        />
        <p className='type-caption flex items-start gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Info aria-hidden className='mt-px size-4 shrink-0' />
          {t('admin.verification.reject.note')}
        </p>
      </Form>
    </FormDialog>
  );
}
