import { zodResolver } from '@hookform/resolvers/zod';
import { Lock, ShieldAlert, ShieldCheck } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { marginPct, MIN_MARGIN_PCT } from '@/api/catalog/seller-pricing-math';
import { useOverrideMarginMutation } from '@/api/catalog/seller-pricing-queries';
import type { MarginOverrideReason } from '@/api/catalog/seller-pricing-types';
import type { SellerOffer } from '@/api/catalog/seller-types';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { FormFieldSelect } from '@/components/forms/common/FormFieldSelect';
import { FormFieldTextarea } from '@/components/forms/common/FormFieldTextarea';
import { DatePicker } from '@/components/forms/DatePicker';
import { FormField } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { useCan } from '@/lib/access';
import { formatMoney } from '@/lib/format';

import { pct, sellerErrorCopy, type SellerErrorCopy } from '../common/sales';

const REASONS: MarginOverrideReason[] = ['CLEARANCE', 'EXPIRING_BATCH', 'STRATEGIC'];
const inDays = (days: number) => {
  const d = new Date();
  d.setDate(d.getDate() + days);
  d.setHours(12, 0, 0, 0);
  return d;
};

/**
 * DLG-202 Nadpisanie marży: margin exception below 5 % (only COMPANY_ADMIN / OWN, `price.belowMargin`).
 * Other roles see the S1 frame: the explanation and a disabled submit.
 */
export function MarginOverrideDialog({
  open,
  onOpenChange,
  offer,
  netPrice,
  onSaved,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  offer: SellerOffer;
  netPrice: string;
  onSaved?: () => void;
}) {
  const { t } = useTranslation();
  const allowed = useCan('price.belowMargin');
  const override = useOverrideMarginMutation();
  const [error, setError] = React.useState<SellerErrorCopy | null>(null);
  const margin = marginPct(netPrice, offer.unitCost);
  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(['CLEARANCE', 'EXPIRING_BATCH', 'STRATEGIC']),
        validUntil: z.date({ message: t('supplier.sales.override.dateRequired') }),
        comment: z.string().trim().min(10, t('supplier.sales.override.commentMin')).max(500),
      }),
    [t],
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => ({ reason: 'EXPIRING_BATCH', validUntil: inDays(7), comment: '' }), []);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset(defaults());
    }
  }, [open, form, defaults]);

  const onValid = async (values: Values) => {
    try {
      await override.mutateAsync({ offerId: offer.id, netPrice, reason: values.reason, validUntil: values.validUntil.toISOString(), comment: values.comment });
      onOpenChange(false);
      onSaved?.();
      toast.success(t('supplier.sales.override.toast'));
    } catch (e) {
      setError(sellerErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.override.title')}
      description={t('supplier.sales.override.subtitle', { product: offer.productName, price: formatMoney(netPrice), margin: pct(margin), min: MIN_MARGIN_PCT })}
      submitLabel={
        <>
          <ShieldCheck aria-hidden />
          {t('supplier.sales.override.submit')}
        </>
      }
      submitDisabled={!allowed}
      submitting={override.isPending}
      error={error ? { title: error.title, description: error.description } : null}
      onSubmit={form.handleSubmit(onValid)}
    >
      {!allowed ? (
        <Notice tone='warning' title={t('supplier.sales.override.notAllowed.title')}>
          {t('supplier.sales.override.notAllowed.text')}
        </Notice>
      ) : null}
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='reason'
          required
          disabled={!allowed}
          label={t('supplier.sales.override.reason')}
          className='sm:w-60'
          options={REASONS.map((r) => ({ value: r, label: t(`supplier.sales.override.reasons.${r}`) }))}
        />
        <FormField
          control={form.control}
          name='validUntil'
          required
          disabled={!allowed}
          label={t('supplier.sales.override.validUntil')}
          render={({ field }) => (
            <DatePicker mode='single' value={field.value} onChange={field.onChange} disabled={!allowed} disabledDays={{ before: new Date() }} />
          )}
        />
        <FormFieldTextarea control={form.control} name='comment' required label={t('supplier.sales.override.comment')} maxLength={500} showCount rows={3} />
        <div className='flex flex-col gap-1.5'>
          <MarginMeter percent={margin} override={allowed ? { approvedBy: 'J. Wiśniewski', approvedAt: new Date() } : null} label={t('supplier.sales.override.after')} />
          <p className='flex items-center gap-1.5 type-caption text-status-warning-fg'>
            <ShieldAlert aria-hidden className='size-3.5' />
            {t('supplier.sales.override.audit')}
          </p>
        </div>
        <InfoNote icon={Lock}>{t('supplier.sales.override.roleNote')}</InfoNote>
      </Form>
    </FormDialog>
  );
}
