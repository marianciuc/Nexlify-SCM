import { zodResolver } from '@hookform/resolvers/zod';
import { Clock } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import { useRejectPlanMutation, type PlanningRun } from '@/api/logistics';
import { FormFieldSelect, FormFieldTextarea } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';

const REASONS = ['LOW_FILL', 'HIGH_COST', 'WINDOWS', 'DRIVERS', 'OTHER'] as const;
const COMMENT_MAX = 500;

const makeSchema = (reasonRequired: string) =>
  z.object({
    reason: z.string().min(1, reasonRequired),
    comment: z.string().max(COMMENT_MAX),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;

export interface RejectPlanDialogProps {
  run: PlanningRun;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-402 Odrzuć plan: reason + comment; shipments go back to the pool (82), toast "Plan odrzucony" (84 DLG-402.01). */
export function RejectPlanDialog({ run, open, onOpenChange }: RejectPlanDialogProps) {
  const { t } = useTranslation();
  const reject = useRejectPlanMutation();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(() => makeSchema(t('logistics.reject.reasonRequired')), [t]);
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { reason: '', comment: '' },
  });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset({ reason: '', comment: '' });
    }
  }, [open, form]);

  const comment = form.watch('comment');

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      await reject.mutateAsync({
        runId: run.id,
        reason: values.reason,
        comment: values.comment.trim(),
      });
      onOpenChange(false);
      toast.success(t('logistics.reject.toast'));
    } catch (e) {
      setError(
        isApiError(e) && e.status === 409
          ? {
              title: t('logistics.common.conflictTitle'),
              description: t('logistics.common.conflictBody'),
            }
          : { title: t('dialog.operationError') }
      );
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.reject.title', { number: run.number })}
      description={t('logistics.reject.description')}
      submitLabel={t('logistics.reject.submit')}
      destructive
      onSubmit={() => void submit()}
      submitting={reject.isPending}
      error={error}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          required
          label={t('logistics.reject.reason')}
          placeholder={t('logistics.reject.reasonPlaceholder')}
          options={REASONS.map(r => ({ value: r, label: t(`logistics.reject.reasons.${r}`) }))}
          className='sm:w-60'
        />
        <div className='grid gap-1'>
          <FormFieldTextarea
            control={form.control}
            name='comment'
            label={t('logistics.reject.comment')}
            placeholder={t('logistics.reject.commentPlaceholder')}
            maxLength={COMMENT_MAX}
            rows={3}
          />
          <p
            className='type-caption text-right tabular-nums text-muted-foreground'
            aria-live='polite'
          >
            {comment.length} / {COMMENT_MAX}
          </p>
        </div>
        <p className='type-caption flex items-center gap-2 rounded-md bg-muted px-3 py-2.5 text-muted-foreground'>
          <Clock aria-hidden className='size-3.5 shrink-0' />
          {t('logistics.reject.note')}
        </p>
      </Form>
    </FormDialog>
  );
}
