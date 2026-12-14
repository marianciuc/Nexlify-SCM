import { Check } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useCatalogCategoryOptionsQuery } from '@/api/platform/queries';
import {
  BATCH_POLICIES,
  VAT_RATES,
  isValidGtin,
  useSaveProductMutation,
  useUnitsQuery,
  type BatchPolicy,
  type ProductView,
} from '@/api/warehouse/products';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { useCan } from '@/lib/access';

import { PRICE_CURRENCY } from '../../trade/TradeAccess';
import { parseDecimal } from '../documents/form-model';
import { useWarehouseError } from '../shared/errors';

export interface ProductDialogProps {
  /** `null` = new product. */
  product: ProductView | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Name typed into the picker's search box, offered as the name of the new product. */
  initialName?: string;
  /** Called with the saved product (before the dialog closes itself). */
  onSaved?: (product: ProductView) => void;
}

interface FormState {
  sku: string;
  name: string;
  gtin: string;
  baseUnit: string;
  vatRate: string;
  batchPolicy: BatchPolicy;
  minShelfDays: string;
  weightKg: string;
  grossWeightKg: string;
  brand: string;
  groupName: string;
  dimensionsMm: string;
  /** Id of a catalogue category; `''` = none. */
  categoryId: string;
  /** Base net sale price (WS-2), `''` = none; only edited with `trade.price.view`. */
  salePriceNet: string;
}

const EMPTY: FormState = {
  sku: '',
  name: '',
  gtin: '',
  baseUnit: 'szt',
  vatRate: '23',
  batchPolicy: 'FEFO',
  minShelfDays: '',
  weightKg: '',
  grossWeightKg: '',
  brand: '',
  groupName: '',
  dimensionsMm: '',
  categoryId: '',
  salePriceNet: '',
};

const NO_CATEGORY = '__none__';

const fromProduct = (p: ProductView): FormState => ({
  sku: p.sku,
  name: p.name,
  gtin: p.gtin ?? '',
  baseUnit: p.baseUnit,
  vatRate: p.vatRate,
  batchPolicy: p.batchPolicy,
  minShelfDays: String(p.minShelfDays),
  weightKg: p.weightKg ? String(p.weightKg).replace('.', ',') : '',
  grossWeightKg: p.grossWeightKg ? String(p.grossWeightKg).replace('.', ',') : '',
  brand: p.brand ?? '',
  groupName: p.groupName ?? '',
  dimensionsMm: p.dimensionsMm ?? '',
  categoryId: p.categoryId ?? '',
  salePriceNet: p.salePriceNet == null ? '' : String(p.salePriceNet).replace('.', ','),
});

/** Net sale price: `12,5` / `12.5000`, up to 4 decimals, zero or more; `null` = not a price. */
const parseSalePrice = (text: string): number | null => {
  const normalized = text.replace(/\s|zł/g, '').replace(',', '.');
  return /^\d+(\.\d{1,4})?$/.test(normalized) ? Number(normalized) : null;
};

/** Optional decimal field: blank → `null`, `undefined` = not a number. */
const optionalDecimal = (text: string): number | null | undefined => {
  if (text.trim() === '') return null;
  const value = parseDecimal(text);
  return value === null || value < 0 ? undefined : value;
};

/** DLG-320 Towar: a company product — SKU and name are enough, a GTIN is optional. */
export function ProductDialog({
  product,
  open,
  onOpenChange,
  initialName,
  onSaved,
}: ProductDialogProps) {
  const { t } = useTranslation();
  const mutation = useSaveProductMutation();
  const units = useUnitsQuery();
  const categoryOptions = useCatalogCategoryOptionsQuery().data;
  const categoryList = Array.isArray(categoryOptions) ? categoryOptions : [];
  const toError = useWarehouseError();
  // the sale price belongs to a role with trade prices: an operator neither sees nor sends it
  const canSeePrices = useCan('trade.price.view');
  const [form, setForm] = React.useState<FormState>(EMPTY);
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setForm(product ? fromProduct(product) : { ...EMPTY, name: initialName ?? '' });
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, product?.id]);

  const set = <K extends keyof FormState>(key: K, value: FormState[K]) =>
    setForm(prev => ({ ...prev, [key]: value }));

  const apiCode = isApiError(mutation.error) ? mutation.error.code : null;
  const apiField = (field: string) =>
    isApiError(mutation.error) ? mutation.error.errors.some(e => e.field === field) : false;

  const gtin = form.gtin.trim();
  const required = t('warehouse.products.dialog.required');
  const numberInvalid = t('warehouse.products.dialog.numberInvalid');
  // Checked before anything is sent; the API answers (taken SKU / GTIN) only decorate the fields afterwards.
  const clientErrors = {
    sku: form.sku.trim() === '' ? required : undefined,
    name: form.name.trim() === '' ? required : undefined,
    // an unchanged GTIN was accepted when it was saved: only a typed one is checked here
    gtin:
      gtin !== '' && gtin !== (product?.gtin ?? '') && !isValidGtin(gtin)
        ? t('warehouse.products.dialog.gtinInvalid')
        : undefined,
    weightKg: optionalDecimal(form.weightKg) === undefined ? numberInvalid : undefined,
    grossWeightKg: optionalDecimal(form.grossWeightKg) === undefined ? numberInvalid : undefined,
    minShelfDays:
      form.minShelfDays.trim() !== '' && !/^\d+$/.test(form.minShelfDays.trim())
        ? t('warehouse.products.dialog.daysInvalid')
        : undefined,
    salePriceNet:
      canSeePrices && form.salePriceNet.trim() !== '' && parseSalePrice(form.salePriceNet) === null
        ? t('trade.product.salePriceInvalid')
        : undefined,
  };
  const apiErrors = {
    sku:
      apiCode === 'PRODUCT_SKU_EXISTS'
        ? t('warehouse.products.dialog.skuTaken', { sku: form.sku.trim().toUpperCase() })
        : undefined,
    salePriceNet: apiField('salePriceNet') ? t('trade.product.salePriceInvalid') : undefined,
    gtin:
      apiCode === 'GTIN_INVALID' || apiField('gtin')
        ? t('warehouse.products.dialog.gtinInvalid')
        : apiCode === 'PRODUCT_GTIN_EXISTS'
          ? t('warehouse.products.dialog.gtinTaken')
          : undefined,
  };
  const shown = (key: keyof typeof clientErrors) =>
    (submitted ? clientErrors[key] : undefined) ??
    (key === 'sku' || key === 'gtin' || key === 'salePriceNet' ? apiErrors[key] : undefined);
  // Field-level codes are shown under their field; everything else is an operation error above the form.
  const fieldCode =
    ['PRODUCT_SKU_EXISTS', 'PRODUCT_GTIN_EXISTS', 'GTIN_INVALID'].includes(apiCode ?? '') ||
    apiField('salePriceNet');
  const error = fieldCode ? null : toError(mutation.error);

  /**
   * Omitting the price KEEPS the stored one; it is removed only by `clearSalePrice: true` (never together with a
   * price). Only a CHANGE is sent: an untouched field must not re-send the stored value (a rename could overwrite a
   * concurrent price change). A role without `trade.price.view` sends neither.
   */
  const salePricePayload = (): { salePriceNet?: number; clearSalePrice?: true } => {
    if (!canSeePrices) return {};
    const before = product?.salePriceNet ?? null;
    const text = form.salePriceNet.trim();
    if (text === '') return before !== null ? { clearSalePrice: true } : {};
    const typed = parseSalePrice(form.salePriceNet)!;
    return typed === before ? {} : { salePriceNet: typed };
  };

  const submit = (event?: React.FormEvent) => {
    // The dialog can sit inside another form (the document line dialog): its submit must not bubble up there.
    event?.stopPropagation();
    setSubmitted(true);
    if (Object.values(clientErrors).some(Boolean)) return;
    mutation.mutate(
      {
        id: product?.id,
        sku: form.sku.trim().toUpperCase(),
        name: form.name.trim(),
        gtin: gtin || null,
        brand: form.brand.trim() || null,
        groupName: form.groupName.trim() || null,
        baseUnit: form.baseUnit,
        vatRate: form.vatRate,
        batchPolicy: form.batchPolicy,
        // blank: the backend applies its default (7 days)
        minShelfDays: form.minShelfDays.trim() === '' ? null : Number(form.minShelfDays),
        weightKg: optionalDecimal(form.weightKg) ?? null,
        grossWeightKg: optionalDecimal(form.grossWeightKg) ?? null,
        dimensionsMm: form.dimensionsMm.trim() || null,
        // PUT replaces the product: the category it had must travel back, or the edit would clear it.
        categoryId: form.categoryId || null,
        ...salePricePayload(),
      },
      {
        onSuccess: saved => {
          toast.success(t('warehouse.products.dialog.saved'));
          onSaved?.(saved);
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={
        product ? t('warehouse.products.dialog.titleEdit') : t('warehouse.products.dialog.titleNew')
      }
      description={
        product ? `${product.sku} · ${product.name}` : t('warehouse.products.dialog.newDescription')
      }
      submitLabel={
        <>
          <Check aria-hidden />
          {t('warehouse.products.dialog.save')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={error}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field
          label={t('warehouse.products.dialog.sku')}
          required
          error={shown('sku')}
          hint={t('warehouse.products.dialog.skuHint')}
        >
          <Input
            value={form.sku}
            onChange={e => set('sku', e.target.value.toUpperCase())}
            className='font-mono'
            maxLength={64}
          />
        </Field>
        <Field label={t('warehouse.products.dialog.name')} required error={shown('name')}>
          <Input value={form.name} onChange={e => set('name', e.target.value)} />
        </Field>
        <Field
          label={t('warehouse.products.dialog.gtin')}
          error={shown('gtin')}
          hint={t('warehouse.products.dialog.gtinHint')}
        >
          <Input
            value={form.gtin}
            onChange={e => set('gtin', e.target.value)}
            inputMode='numeric'
            className='font-mono'
            maxLength={14}
          />
        </Field>
        <Field
          label={t('warehouse.products.dialog.baseUnit')}
          hint={t('warehouse.products.dialog.baseUnitHint')}
        >
          <Select value={form.baseUnit} onValueChange={v => set('baseUnit', v)}>
            <SelectTrigger
              className='w-full min-w-0'
              aria-label={t('warehouse.products.dialog.baseUnit')}
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {(units.data ?? [{ code: form.baseUnit, label: form.baseUnit }]).map(u => (
                <SelectItem key={u.code} value={u.code}>
                  {u.label}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('warehouse.products.dialog.vatRate')}>
          <Select value={form.vatRate} onValueChange={v => set('vatRate', v)}>
            <SelectTrigger
              className='w-full min-w-0'
              aria-label={t('warehouse.products.dialog.vatRate')}
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {VAT_RATES.map(rate => (
                <SelectItem key={rate} value={rate}>
                  {rate === 'ZW' ? t('warehouse.products.dialog.vatExempt') : `${rate} %`}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field
          label={t('warehouse.products.dialog.batchPolicy')}
          hint={t('warehouse.products.dialog.batchPolicyHint')}
        >
          <Select
            value={form.batchPolicy}
            onValueChange={v => set('batchPolicy', v as BatchPolicy)}
          >
            <SelectTrigger
              className='w-full min-w-0'
              aria-label={t('warehouse.products.dialog.batchPolicy')}
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {BATCH_POLICIES.map(policy => (
                <SelectItem key={policy} value={policy}>
                  {t(`warehouse.products.batchPolicy.${policy}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field
          label={t('warehouse.products.dialog.minShelfDays')}
          error={shown('minShelfDays')}
          hint={t('warehouse.products.dialog.minShelfDaysHint')}
        >
          <Input
            value={form.minShelfDays}
            onChange={e => set('minShelfDays', e.target.value)}
            inputMode='numeric'
          />
        </Field>
        <Field label={t('warehouse.products.dialog.weightKg')} error={shown('weightKg')}>
          <Input
            value={form.weightKg}
            onChange={e => set('weightKg', e.target.value)}
            inputMode='decimal'
            suffix='kg'
          />
        </Field>
        <Field label={t('warehouse.products.dialog.grossWeightKg')} error={shown('grossWeightKg')}>
          <Input
            value={form.grossWeightKg}
            onChange={e => set('grossWeightKg', e.target.value)}
            inputMode='decimal'
            suffix='kg'
          />
        </Field>
        <Field
          label={t('warehouse.products.dialog.category')}
          hint={t('warehouse.products.dialog.categoryHint')}
          className='sm:col-span-2'
        >
          <Select
            value={form.categoryId || NO_CATEGORY}
            onValueChange={v => set('categoryId', v === NO_CATEGORY ? '' : v)}
          >
            <SelectTrigger
              className='w-full min-w-0'
              aria-label={t('warehouse.products.dialog.category')}
            >
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value={NO_CATEGORY}>
                {t('warehouse.products.dialog.noCategory')}
              </SelectItem>
              {/* a category the list does not offer (not a leaf) is kept, never dropped */}
              {form.categoryId && !categoryList.some(c => c.id === form.categoryId) ? (
                <SelectItem value={form.categoryId}>{form.categoryId}</SelectItem>
              ) : null}
              {categoryList.map(c => (
                <SelectItem key={c.id} value={c.id}>
                  {c.path.join(' › ')}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        {canSeePrices ? (
          <Field
            label={t('trade.product.salePriceNet')}
            error={shown('salePriceNet')}
            hint={t('trade.product.salePriceHint')}
          >
            <Input
              value={form.salePriceNet}
              onChange={e => set('salePriceNet', e.target.value)}
              inputMode='decimal'
              suffix={PRICE_CURRENCY}
            />
          </Field>
        ) : null}
        <Field label={t('warehouse.products.dialog.brand')}>
          <Input value={form.brand} onChange={e => set('brand', e.target.value)} />
        </Field>
        <Field label={t('warehouse.products.dialog.groupName')}>
          <Input value={form.groupName} onChange={e => set('groupName', e.target.value)} />
        </Field>
        <Field
          label={t('warehouse.products.dialog.dimensionsMm')}
          hint={t('warehouse.products.dialog.dimensionsHint')}
        >
          <Input
            value={form.dimensionsMm}
            onChange={e => set('dimensionsMm', e.target.value)}
            placeholder='600×400×400'
          />
        </Field>
      </div>
    </FormDialog>
  );
}
