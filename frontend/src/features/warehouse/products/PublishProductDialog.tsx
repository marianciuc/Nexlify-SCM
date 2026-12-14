import { Store } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePublishProductMutation, type ProductView } from '@/api/warehouse/products';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';

import { parseDecimal } from '../documents/form-model';
import { useWarehouseError } from '../shared/errors';

export interface PublishProductDialogProps {
  product: ProductView | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

const wholeNumber = (text: string, min: number): number | null | undefined => {
  if (text.trim() === '') return null;
  return /^\d+$/.test(text.trim()) && Number(text) >= min ? Number(text) : undefined;
};

/** DLG-321 Wystaw na rynku: net price and ordering terms; the marketplace offer is created from the product. */
export function PublishProductDialog({ product, open, onOpenChange }: PublishProductDialogProps) {
  const { t } = useTranslation();
  const mutation = usePublishProductMutation();
  const toError = useWarehouseError();
  const [price, setPrice] = React.useState('');
  const [moq, setMoq] = React.useState('');
  const [multiple, setMultiple] = React.useState('');
  const [leadTime, setLeadTime] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setPrice(product?.unitCost ? String(product.unitCost).replace('.', ',') : '');
    setMoq('');
    setMultiple('');
    setLeadTime('');
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, product?.id]);

  if (!product) return null;
  const netPrice = parseDecimal(price);
  const errors = {
    price: netPrice === null || netPrice <= 0 ? t('warehouse.products.publish.priceInvalid') : undefined,
    moq: wholeNumber(moq, 1) === undefined ? t('warehouse.products.publish.numberInvalid') : undefined,
    multiple: wholeNumber(multiple, 1) === undefined ? t('warehouse.products.publish.numberInvalid') : undefined,
    leadTime: wholeNumber(leadTime, 0) === undefined ? t('warehouse.products.publish.numberInvalid') : undefined,
  };

  const submit = () => {
    setSubmitted(true);
    if (Object.values(errors).some(Boolean)) return;
    mutation.mutate(
      {
        productId: product.id,
        netPrice: netPrice!.toFixed(2),
        moq: wholeNumber(moq, 1) ?? null,
        multiple: wholeNumber(multiple, 1) ?? null,
        leadTimeDays: wholeNumber(leadTime, 0) ?? null,
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.products.publish.published'));
          onOpenChange(false);
        },
      }
    );
  };
  const shown = (key: keyof typeof errors) => (submitted ? errors[key] : undefined);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.products.publish.title')}
      description={`${product.sku} · ${product.name}`}
      submitLabel={
        <>
          <Store aria-hidden />
          {t('warehouse.products.publish.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      // 402 plan errors (MODULE_NOT_ENABLED …) are answered by the global PlanUpgradeDialog; toError() is null for them.
      error={toError(mutation.error)}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('warehouse.products.publish.price')} required error={shown('price')}>
          <Input inputMode='decimal' value={price} onChange={e => setPrice(e.target.value)} suffix='zł' />
        </Field>
        <Field label={t('warehouse.products.publish.leadTime')} error={shown('leadTime')}>
          <Input inputMode='numeric' value={leadTime} onChange={e => setLeadTime(e.target.value)} suffix={t('warehouse.products.publish.days')} />
        </Field>
        <Field label={t('warehouse.products.publish.moq')} hint={t('warehouse.products.publish.moqHint')} error={shown('moq')}>
          <Input inputMode='numeric' value={moq} onChange={e => setMoq(e.target.value)} suffix={product.baseUnitLabel} />
        </Field>
        <Field label={t('warehouse.products.publish.multiple')} hint={t('warehouse.products.publish.multipleHint')} error={shown('multiple')}>
          <Input inputMode='numeric' value={multiple} onChange={e => setMultiple(e.target.value)} suffix={product.baseUnitLabel} />
        </Field>
      </div>
    </FormDialog>
  );
}
