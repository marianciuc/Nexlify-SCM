import { zodResolver } from '@hookform/resolvers/zod';
import { Bell, Check } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useSetCommissionRateMutation, type CommissionRate } from '@/api/finance';
import { FormField, FormFieldSelect } from '@/components/forms/common';
import { DatePicker } from '@/components/forms/DatePicker';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { HintBox } from '@/features/buyer/shared/Notice';

import { formatRate } from '../common';
import { financeOperationError } from '../errors';

const startOfToday = () => {
  const d = new Date();
  d.setHours(0, 0, 0, 0);
  return d;
};
const isoDay = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const firstOfNextMonth = () => {
  const d = startOfToday();
  return new Date(d.getFullYear(), d.getMonth() + 1, 1);
};

/** The rate in force today (a scheduled change has not started yet). */
const currentRate = (r: CommissionRate) => (r.status === 'SCHEDULED' ? (r.previousRate ?? r.rate) : r.rate);

interface RateDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  rates: CommissionRate[];
  /** Pre-selected category (row action); defaults to the first one. */
  categoryId?: string;
}

/** DLG-601 Stawka prowizji (Figma 109:2243): category, new rate (NumberStepper), valid-from date. */
export function RateDialog({ open, onOpenChange, rates, categoryId }: RateDialogProps) {
  const { t } = useTranslation();
  const save = useSetCommissionRateMutation();
  const schema = React.useMemo(
    () =>
      z
        .object({
          categoryId: z.string().min(1, t('finance.rates.dialog.categoryRequired')),
          rate: z.number({ invalid_type_error: t('finance.rates.dialog.rateRange') }).min(0, t('finance.rates.dialog.rateRange')).max(30, t('finance.rates.dialog.rateRange')),
          validFrom: z.date({ required_error: t('finance.rates.dialog.validFromRequired') }).refine((d) => d >= startOfToday(), t('finance.rates.dialog.validFromPast')),
        })
        .refine(
          (v) => {
            const r = rates.find((x) => x.categoryId === v.categoryId);
            return !r || r.rate !== v.rate;
          },
          { path: ['rate'], message: t('finance.rates.dialog.rateSame') }
        ),
    [rates, t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => {
    const r = rates.find((x) => x.categoryId === categoryId) ?? rates[0];
    return { categoryId: r?.categoryId ?? '', rate: r ? currentRate(r) + 0.5 : 5, validFrom: firstOfNextMonth() };
  }, [categoryId, rates]);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });
  const selectedId = useWatch({ control: form.control, name: 'categoryId' });
  const selected = rates.find((r) => r.categoryId === selectedId);

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      save.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await save.mutateAsync({ categoryId: values.categoryId, rate: values.rate, validFrom: isoDay(values.validFrom) });
      toast.success(t('finance.rates.dialog.saved'));
      onOpenChange(false);
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('finance.rates.dialog.title')}
      description={t('finance.rates.dialog.description')}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('finance.rates.dialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={save.isPending}
      error={financeOperationError(t, save.error, 'finance.rates')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='categoryId'
          label={t('finance.rates.dialog.category')}
          placeholder={t('finance.rates.dialog.categoryPlaceholder')}
          required
          options={rates.map((r) => ({ value: r.categoryId, label: r.category }))}
        />
        <FormField
          control={form.control}
          name='rate'
          label={t('finance.rates.dialog.rate')}
          required
          hint={selected ? t('finance.rates.dialog.rateHint', { rate: formatRate(currentRate(selected)) }) : undefined}
          render={({ field }) => <NumberStepper value={field.value} onValueChange={field.onChange} min={0} max={30} step={0.5} unit='%' hint={null} name={field.name} />}
        />
        <FormField
          control={form.control}
          name='validFrom'
          label={t('finance.rates.dialog.validFrom')}
          required
          render={({ field }) => (
            <DatePicker mode='single' value={field.value} onChange={field.onChange} disabledDays={{ before: startOfToday() }} />
          )}
        />
        {selected ? <HintBox icon={Bell}>{t('finance.rates.dialog.notice', { count: selected.sellerCount })}</HintBox> : null}
      </Form>
    </FormDialog>
  );
}
