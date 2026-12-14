import { zodResolver } from '@hookform/resolvers/zod';
import { useNavigate } from '@tanstack/react-router';
import { Send } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { gross23, lineNet } from '@/api/catalog/offers-pricing';
import { useOpenDisputeMutation } from '@/api/orders/purchase-queries';
import type { DisputeReason, PurchaseOrder } from '@/api/orders/purchase-types';
import { FormFieldSelect } from '@/components/forms/common/FormFieldSelect';
import { FormFieldTextarea } from '@/components/forms/common/FormFieldTextarea';
import { FileUpload, type UploadItem } from '@/components/forms/FileUpload';
import { FormField } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { formatCountdown, formatDateTime, formatMoney, formatNumber } from '@/lib/format';

import { apiErrorCopy, errorCodeLabel, type ApiErrorCopy } from '../shared/api-error';

export const DISPUTE_WINDOW_MS = 72 * 3600 * 1000;
const REASONS: DisputeReason[] = ['shortage', 'damage', 'mismatch', 'other'];

export interface DisputeDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: PurchaseOrder;
}

/** DLG-106 Zgłoś spór (≤ 72 h after delivery): reason, line, quantity, claim value, description, photos. */
export function DisputeDialog({ open, onOpenChange, order }: DisputeDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const dispute = useOpenDisputeMutation();
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);
  const [files, setFiles] = React.useState<UploadItem[]>([]);

  const schema = React.useMemo(
    () =>
      z.object({
        reason: z.enum(['shortage', 'damage', 'mismatch', 'other'], { message: t('buyer.disputeDialog.required') }),
        offerId: z.string().min(1, t('buyer.disputeDialog.required')),
        quantity: z.number().int().min(1),
        description: z.string().trim().min(10, t('buyer.disputeDialog.descriptionMin')).max(500),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback(
    (): Values => ({ reason: 'damage', offerId: order.lines[order.lines.length - 1]?.offerId ?? '', quantity: 1, description: '' }),
    [order.lines]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });

  React.useEffect(() => {
    if (open) {
      setError(null);
      setFiles([]);
      form.reset(defaults());
    }
  }, [open, form, defaults]);

  const offerId = useWatch({ control: form.control, name: 'offerId' });
  const quantity = useWatch({ control: form.control, name: 'quantity' });
  const line = order.lines.find((l) => l.offerId === offerId);
  const claim = line ? gross23(lineNet(line.unitPrice, quantity || 0)) : '0.00';

  const deliveredAt = order.shipment?.deliveredAt ?? order.history.find((h) => h.status === 'DELIVERED')?.at;
  const deadline = deliveredAt ? new Date(Date.parse(deliveredAt) + DISPUTE_WINDOW_MS) : null;

  const onValid = async (values: Values) => {
    try {
      const updated = await dispute.mutateAsync({ orderId: order.id, ...values, attachments: files.map((f) => f.name) });
      onOpenChange(false);
      toast.success(t('buyer.disputeDialog.toast', { number: updated.dispute?.number ?? '' }));
      // DLG-106.01 → SCR-123 Spór — szczegóły.
      void navigate({ href: `/buyer/claims/${encodeURIComponent(updated.dispute?.number ?? '')}` });
    } catch (e) {
      setError(apiErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('buyer.disputeDialog.title')}
      description={
        deadline
          ? t('buyer.disputeDialog.subtitle', {
              order: order.number,
              seller: order.seller.name,
              left: formatCountdown(deadline.getTime() - Date.now(), { prefix: false }),
              deadline: formatDateTime(deadline),
            })
          : `${order.number} · ${order.seller.name}`
      }
      submitLabel={
        <>
          <Send aria-hidden />
          {t('buyer.disputeDialog.submit')}
        </>
      }
      submitting={dispute.isPending}
      error={error ? { title: error.title, description: <span className='type-mono'>{errorCodeLabel(error)}</span> } : null}
      onSubmit={form.handleSubmit(onValid)}
    >
      <Form {...form}>
        <div className='grid gap-4 sm:grid-cols-2'>
          <FormFieldSelect
            control={form.control}
            name='reason'
            required
            label={t('buyer.disputeDialog.reason')}
            options={REASONS.map((r) => ({ value: r, label: t(`buyer.disputeDialog.reasons.${r}`) }))}
          />
          <FormFieldSelect
            control={form.control}
            name='offerId'
            required
            label={t('buyer.disputeDialog.line')}
            options={order.lines.map((l) => ({ value: l.offerId, label: l.productName }))}
          />
          <FormField
            control={form.control}
            name='quantity'
            required
            label={t('buyer.disputeDialog.quantity')}
            render={({ field }) => (
              <NumberStepper
                value={field.value}
                onValueChange={field.onChange}
                min={1}
                max={line?.quantity}
                unit={line?.unit}
                hint={line?.unit ?? null}
              />
            )}
          />
          <div className='flex flex-col gap-1.5'>
            <Label htmlFor='dlg106-claim'>{t('buyer.disputeDialog.claim')}</Label>
            <Input id='dlg106-claim' readOnly value={t('buyer.disputeDialog.claimValue', { amount: formatMoney(claim) })} aria-describedby='dlg106-claim-hint' />
            <p id='dlg106-claim-hint' className='type-caption text-muted-foreground'>
              {line ? t('buyer.disputeDialog.claimHint', { qty: formatNumber(quantity || 0), price: formatMoney(line.unitPrice) }) : null}
            </p>
          </div>
        </div>
        <FormFieldTextarea
          control={form.control}
          name='description'
          required
          label={t('buyer.disputeDialog.description')}
          maxLength={500}
          showCount
          rows={3}
        />
        <FileUpload
          label={t('buyer.disputeDialog.photos')}
          multiple
          items={files}
          accept={['image/jpeg', 'image/png', 'application/pdf']}
          onFilesSelected={(selected) =>
            setFiles((prev) => [...prev, ...selected.map((f) => ({ id: `${f.name}-${f.size}`, name: f.name, size: f.size, status: 'done' as const }))])
          }
          onRemove={(id) => setFiles((prev) => prev.filter((f) => f.id !== id))}
        />
      </Form>
    </FormDialog>
  );
}
