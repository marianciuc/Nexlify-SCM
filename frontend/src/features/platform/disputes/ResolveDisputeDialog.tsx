import { zodResolver } from '@hookform/resolvers/zod';
import { Gavel, Info, Truck } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useResolveDisputeMutation } from '@/api/disputes/queries';
import type { Dispute, DisputeDecision } from '@/api/disputes/types';
import { isApiError } from '@/api/http';
import { FormFieldTextarea } from '@/components/forms/common';
import { FormField } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Form } from '@/components/ui/form';
import { formatMoney } from '@/lib/format';

import { operationError } from '../common/errors';

const DECISIONS: DisputeDecision[] = ['CREDIT', 'REFUND', 'ACCEPT'];
const NOTE_MAX = 500;

export interface ResolveDisputeDialogProps {
  dispute: Dispute;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** 84 DLG-721.01: → SCR-723. */
  onDone: () => void;
}

/** "FK/2026/11/00004" is assigned by billing; the dialog previews the next number of the fixture sequence. */
const PREVIEW_CREDIT_NOTE = 'FK/2026/11/00004';

/**
 * DLG-721 Rozstrzygnięcie sporu (Figma 95:3061; X1 132:62343 CREDIT_EXCEEDS_INVOICE): Korekta (credit note) /
 * Zwrot (full refund) / Odrzucenie (claim rejected), gross amount ≤ invoice, justification, "Co się stanie".
 */
export function ResolveDisputeDialog({ dispute, open, onOpenChange, onDone }: ResolveDisputeDialogProps) {
  const { t } = useTranslation();
  const resolve = useResolveDisputeMutation();
  const max = Number(dispute.invoice.totalGross);

  const schema = React.useMemo(
    () =>
      z
        .object({
          decision: z.enum(['CREDIT', 'REFUND', 'ACCEPT']),
          amount: z.number({ invalid_type_error: t('admin.disputes.resolve.amountRequired') }).min(0),
          justification: z.string().trim().min(1, t('admin.disputes.resolve.justificationRequired')).max(NOTE_MAX),
        })
        .refine((v) => v.decision === 'ACCEPT' || v.amount > 0, { path: ['amount'], message: t('admin.disputes.resolve.amountRequired') }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({ decision: dispute.sellerProposal === 'REFUND' ? 'REFUND' : 'CREDIT', amount: Number(dispute.claimAmount), justification: '' }),
    [dispute]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });
  const decision = useWatch({ control: form.control, name: 'decision' });
  const amount = useWatch({ control: form.control, name: 'amount' });

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      resolve.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await resolve.mutateAsync({
        disputeId: dispute.id,
        decision: values.decision,
        amount: values.decision === 'ACCEPT' ? '0.00' : values.amount.toFixed(2),
        justification: values.justification.trim(),
      });
      toast.success(t(`admin.disputes.resolve.toast.${values.decision}`), { description: dispute.number });
      onOpenChange(false);
      onDone();
    } catch {
      // shown in the dialog Alert
    }
  });

  const exceeds = isApiError(resolve.error) && resolve.error.code === 'CREDIT_EXCEEDS_INVOICE';
  const error = exceeds
    ? { title: t('admin.disputes.errors.CREDIT_EXCEEDS_INVOICE.title'), description: t('admin.disputes.errors.CREDIT_EXCEEDS_INVOICE.description', { max: formatMoney(dispute.invoice.totalGross) }) }
    : operationError(t, resolve.error, 'admin.disputes');

  const amountText = formatMoney(Number.isFinite(amount) ? amount.toFixed(2) : '0');

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.disputes.resolve.title')}
      description={`${dispute.number} · ${dispute.orderNumber}`}
      submitLabel={
        <>
          <Gavel aria-hidden />
          {t('admin.disputes.resolve.submit')}
        </>
      }
      onSubmit={submit}
      submitting={resolve.isPending}
      error={error}
    >
      <Form {...form}>
        <FormField
          control={form.control}
          name='decision'
          label={t('admin.disputes.resolve.decision')}
          render={({ field }) => (
            <RadioCardGroup value={field.value} onValueChange={field.onChange} className='grid-cols-1 sm:grid-cols-3'>
              {DECISIONS.map((value) => (
                <RadioCard
                  key={value}
                  value={value}
                  icon={Truck}
                  title={t(`admin.disputes.resolve.decisions.${value}.title`)}
                  description={t(`admin.disputes.resolve.decisions.${value}.description`)}
                />
              ))}
            </RadioCardGroup>
          )}
        />
        {decision === 'ACCEPT' ? null : (
          <FormField
            control={form.control}
            name='amount'
            label={t('admin.disputes.resolve.amount')}
            required
            render={({ field, fieldState }) => (
              <NumberStepper
                value={field.value}
                onValueChange={field.onChange}
                min={0}
                step={0.01}
                unit='zł'
                hint={t('admin.disputes.resolve.amountMax', { max: formatMoney(dispute.invoice.totalGross) })}
                error={fieldState.error?.message}
                aria-label={t('admin.disputes.resolve.amount')}
              />
            )}
          />
        )}
        <FormFieldTextarea
          control={form.control}
          name='justification'
          label={t('admin.disputes.resolve.justification')}
          required
          placeholder={t('admin.disputes.resolve.justificationPlaceholder')}
          maxLength={NOTE_MAX}
          showCount
        />
        {exceeds ? null : (
          <Alert tone='info' layout='inline'>
            <Info aria-hidden />
            <AlertTitle className='line-clamp-none'>{t('admin.disputes.resolve.whatHappens')}</AlertTitle>
            <AlertDescription>
              {t(`admin.disputes.resolve.effect.${decision}`, {
                creditNote: PREVIEW_CREDIT_NOTE,
                invoice: dispute.invoice.number,
                amount: amountText,
                total: formatMoney(dispute.invoice.totalGross),
                max,
              })}
            </AlertDescription>
          </Alert>
        )}
      </Form>
    </FormDialog>
  );
}
