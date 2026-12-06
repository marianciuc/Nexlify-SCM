import { Bell } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useSaveStockLevelMutation, type StockLevel } from '@/api/warehouse';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';

import { useWarehouseError } from '../shared/errors';

const NOTIFY_ROLES: StockLevel['notify'] = ['WSV', 'SAL', 'OWN'];

export interface StockLevelDialogProps {
  stock: StockLevel | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** Whole non-negative number, `null` for blank, `undefined` when it is not one. */
const wholeNumber = (text: string): number | null | undefined => {
  const value = text.trim();
  if (value === '') return null;
  return /^\d+$/.test(value) ? Number(value) : undefined;
};

/**
 * DLG-302 Poziomy zapasu (84 DLG-302.01 Zapisz → toast, .02 Anuluj): minimum (= reorder point, the
 * StockLevelLow threshold), maximum and the quantity to reorder. Server rule: maximum >= minimum.
 */
export function StockLevelDialog({ stock, open, onOpenChange }: StockLevelDialogProps) {
  const { t } = useTranslation();
  const mutation = useSaveStockLevelMutation();
  const toError = useWarehouseError();
  const [min, setMin] = React.useState('');
  const [max, setMax] = React.useState('');
  const [reorderQty, setReorderQty] = React.useState('');
  const [notify, setNotify] = React.useState<StockLevel['notify']>([]);
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open && stock) {
      setMin(String(stock.reorderPoint));
      setMax(stock.max == null ? '' : String(stock.max));
      setReorderQty(stock.reorderQty == null ? '' : String(stock.reorderQty));
      setNotify(stock.notify);
      setSubmitted(false);
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, stock?.id]);

  if (!stock) return null;
  const available = stock.onHand - stock.reserved - stock.blocked;

  const minValue = wholeNumber(min);
  const maxValue = wholeNumber(max);
  const qtyValue = wholeNumber(reorderQty);
  const errors = {
    min: minValue === null || minValue === undefined ? t('warehouse.stockLevel.minInvalid') : undefined,
    max:
      maxValue === undefined
        ? t('warehouse.stockLevel.numberInvalid')
        : maxValue !== null && typeof minValue === 'number' && maxValue < minValue
          ? t('warehouse.stockLevel.maxBelowMin', { min: minValue })
          : undefined,
    reorderQty:
      qtyValue === undefined || qtyValue === 0 ? t('warehouse.stockLevel.reorderQtyInvalid') : undefined,
    notify: notify.length === 0 ? t('warehouse.stockLevel.notifyRequired') : undefined,
  };
  // A field error from the server (e.g. max < min seen by another session) lands on its field too.
  const serverField = (field: string) =>
    isApiError(mutation.error) && mutation.error.errors.some(e => e.field === field)
      ? t(field === 'max' ? 'warehouse.stockLevel.maxBelowMin' : 'warehouse.stockLevel.numberInvalid', { min })
      : undefined;
  const shown = (key: 'min' | 'max' | 'reorderQty') =>
    (submitted ? errors[key] : undefined) ?? serverField(key);
  const serverHandled = isApiError(mutation.error) && mutation.error.code === 'REORDER_POINT_INVALID';

  const submit = () => {
    setSubmitted(true);
    if (Object.values(errors).some(Boolean)) return;
    mutation.mutate(
      {
        id: stock.id,
        min: minValue as number,
        max: maxValue ?? null,
        reorderQty: qtyValue ?? null,
        notify,
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.stockLevel.saved'));
          onOpenChange(false);
        },
      }
    );
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.stockLevel.title')}
      description={t('warehouse.stockLevel.description', {
        product: stock.productName,
        warehouse: stock.warehouseCode,
      })}
      submitLabel={t('warehouse.stockLevel.save')}
      onSubmit={submit}
      submitting={mutation.isPending}
      error={serverHandled ? null : toError(mutation.error)}
    >
      <div className='grid gap-4 sm:grid-cols-3'>
        <Field
          label={t('warehouse.stockLevel.min')}
          hint={t('warehouse.stockLevel.minHint')}
          required
          error={shown('min')}
        >
          <Input inputMode='numeric' value={min} onChange={e => setMin(e.target.value)} suffix={t('warehouse.common.pcs')} />
        </Field>
        <Field label={t('warehouse.stockLevel.max')} hint={t('warehouse.stockLevel.maxHint')} error={shown('max')}>
          <Input inputMode='numeric' value={max} onChange={e => setMax(e.target.value)} suffix={t('warehouse.common.pcs')} />
        </Field>
        <Field
          label={t('warehouse.stockLevel.reorderQty')}
          hint={t('warehouse.stockLevel.reorderQtyHint')}
          error={shown('reorderQty')}
        >
          <Input
            inputMode='numeric'
            value={reorderQty}
            onChange={e => setReorderQty(e.target.value)}
            suffix={t('warehouse.common.pcs')}
          />
        </Field>
      </div>
      <fieldset className='flex flex-col gap-2'>
        <legend className='type-body-strong mb-2 text-foreground'>{t('warehouse.stockLevel.notify')}</legend>
        {NOTIFY_ROLES.map(role => {
          const id = `stock-level-notify-${role}`;
          return (
            <div key={role} className='flex items-center gap-2'>
              <Checkbox
                id={id}
                checked={notify.includes(role)}
                onCheckedChange={checked =>
                  setNotify(prev => (checked ? [...prev, role] : prev.filter(r => r !== role)))
                }
              />
              <Label htmlFor={id} className='type-body font-normal'>
                {t(`warehouse.stockLevel.roles.${role}`)}
              </Label>
            </div>
          );
        })}
        {submitted && errors.notify ? (
          <p role='alert' className='type-caption text-destructive'>
            {errors.notify}
          </p>
        ) : null}
      </fieldset>
      <InfoNote icon={Bell} iconClassName='mt-0' className='items-center'>
        {t('warehouse.stockLevel.hint', { count: minValue ?? 0, available })}
      </InfoNote>
    </FormDialog>
  );
}
