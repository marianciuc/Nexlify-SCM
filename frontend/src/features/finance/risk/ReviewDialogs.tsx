import { zodResolver } from '@hookform/resolvers/zod';
import { Ban, Check, Info } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import {
  useApproveRiskReviewMutation,
  useRejectRiskReviewMutation,
  type RiskReview,
} from '@/api/finance';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { formatMoney } from '@/lib/format';

import { financeOperationError } from '../errors';

const TEXT_MAX = 500;
const CONDITIONS = ['PREPAYMENT', 'NONE'] as const;
const REASONS = ['CREDIT_LIMIT', 'PAYMENT_DELAYS', 'SUSPECTED_FRAUD', 'OTHER'] as const;

interface ReviewDialogProps {
  review: RiskReview;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** After a successful decision (84 DLG-603.01 / DLG-604.01: → SCR-605). */
  onDone: () => void;
}

/** DLG-603 Zatwierdź zamówienie (Figma 95:4218): optional condition, required comment; the order continues the saga. */
export function ApproveReviewDialog({ review, open, onOpenChange, onDone }: ReviewDialogProps) {
  const { t } = useTranslation();
  const approve = useApproveRiskReviewMutation();
  const schema = React.useMemo(
    () =>
      z.object({
        condition: z.enum(CONDITIONS),
        comment: z.string().trim().min(1, t('finance.risk.approve.commentRequired')).max(TEXT_MAX),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { condition: 'PREPAYMENT', comment: '' } });

  React.useEffect(() => {
    if (open) {
      form.reset({ condition: 'PREPAYMENT', comment: '' });
      approve.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await approve.mutateAsync({ reviewId: review.id, condition: values.condition, comment: values.comment });
      toast.success(t('finance.risk.approve.done'), { description: review.orderNumber });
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
      title={t('finance.risk.approve.title')}
      description={t('finance.risk.approve.description', { number: review.orderNumber, buyer: review.buyer.name, amount: formatMoney(review.amountGross) })}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('finance.risk.approve.submit')}
        </>
      }
      onSubmit={submit}
      submitting={approve.isPending}
      error={financeOperationError(t, approve.error, 'finance.risk')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='condition'
          label={t('finance.risk.approve.condition')}
          options={CONDITIONS.map((value) => ({ value, label: t(`finance.risk.approve.conditions.${value}`) }))}
        />
        <FormFieldTextarea
          control={form.control}
          name='comment'
          label={t('finance.risk.approve.comment')}
          required
          placeholder={t('finance.risk.approve.commentPlaceholder')}
          maxLength={TEXT_MAX}
          showCount
        />
        <InfoNote icon={Info}>{t('finance.risk.approve.notice')}</InfoNote>
      </Form>
    </FormDialog>
  );
}

/** DLG-604 Odrzuć zamówienie (Figma 95:4575): reason + message to the buyer; irreversible (order cancelled). */
export function RejectReviewDialog({ review, open, onOpenChange, onDone }: ReviewDialogProps) {
  const { t } = useTranslation();
  const reject = useRejectRiskReviewMutation();
  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(REASONS, { required_error: t('finance.risk.reject.reasonRequired'), invalid_type_error: t('finance.risk.reject.reasonRequired') }),
        message: z.string().trim().min(1, t('finance.risk.reject.messageRequired')).max(TEXT_MAX),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => ({ reason: 'CREDIT_LIMIT', message: t('finance.risk.reject.messageDefault') }), [t]);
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
      await reject.mutateAsync({ reviewId: review.id, reason: values.reason, message: values.message });
      toast.success(t('finance.risk.reject.done'), { description: review.orderNumber });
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
      title={t('finance.risk.reject.title')}
      description={t('finance.risk.reject.description', { number: review.orderNumber })}
      submitLabel={
        <>
          <Ban aria-hidden />
          {t('finance.risk.reject.submit')}
        </>
      }
      destructive
      onSubmit={submit}
      submitting={reject.isPending}
      error={financeOperationError(t, reject.error, 'finance.risk')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          label={t('finance.risk.reject.reason')}
          placeholder={t('finance.risk.reject.reasonPlaceholder')}
          required
          options={REASONS.map((value) => ({ value, label: t(`finance.risk.reject.reasons.${value}`) }))}
        />
        <FormFieldTextarea
          control={form.control}
          name='message'
          label={t('finance.risk.reject.message')}
          required
          maxLength={TEXT_MAX}
          showCount
        />
        <Notice align='center' tone='danger' title={t('finance.risk.reject.warningTitle')} description={t('finance.risk.reject.warningDescription')} />
      </Form>
    </FormDialog>
  );
}
