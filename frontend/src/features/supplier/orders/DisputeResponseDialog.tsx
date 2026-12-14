import { zodResolver } from '@hookform/resolvers/zod';
import { Ban, ReceiptText, Send, Truck } from 'lucide-react';
import * as React from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useDisputeResponseMutation } from '@/api/orders/sales-queries';
import type { DisputePosition, SalesOrder } from '@/api/orders/sales-types';
import { FormFieldTextarea } from '@/components/forms/common/FormFieldTextarea';
import { FileUpload, type UploadItem } from '@/components/forms/FileUpload';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { Label } from '@/components/ui/label';
import { formatMoney, formatQuantity } from '@/lib/format';

import { sellerErrorCopy, type SellerErrorCopy } from '../common/sales';

const POSITIONS: Array<{ value: DisputePosition; icon: typeof Truck }> = [
  { value: 'credit', icon: ReceiptText },
  { value: 'reship', icon: Truck },
  { value: 'reject', icon: Ban },
];

/** DLG-209 Odpowiedź na spór: seller position (credit note / re-shipment / rejection), comment, evidence. */
export function DisputeResponseDialog({ open, onOpenChange, order }: { open: boolean; onOpenChange: (open: boolean) => void; order: SalesOrder }) {
  const { t } = useTranslation();
  const respond = useDisputeResponseMutation();
  const [error, setError] = React.useState<SellerErrorCopy | null>(null);
  const [files, setFiles] = React.useState<UploadItem[]>([]);
  const claim = order.disputeClaim;
  const schema = React.useMemo(
    () =>
      z.object({
        position: z.enum(['credit', 'reship', 'reject']),
        comment: z.string().trim().min(10, t('supplier.sales.disputeResponse.commentMin')).max(500),
      }),
    [t],
  );
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { position: 'credit', comment: '' } });

  const evidence = React.useCallback(
    (): UploadItem[] =>
      order.goodsIssue ? [{ id: 'wz', name: `${order.goodsIssue.number}.pdf`, size: 0.3 * 1024 * 1024, status: 'done' }] : [],
    [order.goodsIssue],
  );

  React.useEffect(() => {
    if (open) {
      setError(null);
      setFiles(evidence());
      form.reset({ position: 'credit', comment: '' });
    }
  }, [open, form, evidence]);

  const onValid = async (values: Values) => {
    if (values.position === 'reject' && files.length === 0) {
      setError({ code: 'EVIDENCE_REQUIRED', title: t('supplier.sales.disputeResponse.evidenceTitle'), description: t('supplier.sales.disputeResponse.evidenceText') });
      return;
    }
    try {
      await respond.mutateAsync({ orderId: order.id, ...values, attachments: files.map((f) => f.name) });
      onOpenChange(false);
      toast.success(t('supplier.sales.disputeResponse.toast'));
    } catch (e) {
      setError(sellerErrorCopy(t, e));
    }
  };

  const reasonLabel = order.dispute ? t(`supplier.sales.disputeResponse.reasons.${order.dispute.reason}`) : '';
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('supplier.sales.disputeResponse.title')}
      description={
        claim
          ? t('supplier.sales.disputeResponse.subtitle', {
              dispute: order.dispute?.number ?? '',
              order: order.number,
              buyer: order.buyer.name,
              reason: reasonLabel,
              qty: formatQuantity(claim.quantity, claim.unit),
              value: formatMoney(claim.value),
            })
          : order.number
      }
      submitLabel={
        <>
          <Send aria-hidden />
          {t('supplier.sales.disputeResponse.submit')}
        </>
      }
      submitting={respond.isPending}
      error={error ? { title: error.title, description: error.description } : null}
      onSubmit={form.handleSubmit(onValid)}
    >
      {claim ? (
        <section aria-labelledby='dlg209-claim' className='flex flex-col gap-2 rounded-lg bg-muted p-4'>
          <h3 id='dlg209-claim' className='type-heading-3 text-foreground'>
            {t('supplier.sales.disputeResponse.claimTitle')}
          </h3>
          <p className='type-body text-muted-foreground'>„{claim.description}”</p>
          <KeyValueList
            density='compact'
            items={[
              { id: 'line', label: t('supplier.sales.disputeResponse.line'), value: claim.lineName },
              { id: 'qty', label: t('supplier.sales.disputeResponse.quantity'), value: formatQuantity(claim.quantity, claim.unit) },
              { id: 'pod', label: t('supplier.sales.disputeResponse.pod'), value: claim.pod },
            ]}
          />
        </section>
      ) : null}
      <Form {...form}>
        <div className='flex flex-col gap-2'>
          <Label id='dlg209-position'>{t('supplier.sales.disputeResponse.position')}</Label>
          <Controller
            control={form.control}
            name='position'
            render={({ field }) => (
              <RadioCardGroup aria-labelledby='dlg209-position' value={field.value} onValueChange={field.onChange} className='grid gap-3 sm:grid-cols-3'>
                {POSITIONS.map((p) => (
                  <RadioCard
                    key={p.value}
                    value={p.value}
                    icon={p.icon}
                    title={t(`supplier.sales.disputeResponse.positions.${p.value}.title`)}
                    description={t(`supplier.sales.disputeResponse.positions.${p.value}.text`, {
                      value: claim ? formatMoney(claim.value) : '',
                      qty: claim ? formatQuantity(claim.quantity, claim.unit) : '',
                    })}
                  />
                ))}
              </RadioCardGroup>
            )}
          />
        </div>
        <FormFieldTextarea control={form.control} name='comment' required label={t('supplier.sales.disputeResponse.comment')} maxLength={500} showCount rows={3} />
        <FileUpload
          label={t('supplier.sales.disputeResponse.evidence')}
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
