import { Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useLocationsQuery } from '@/api/warehouse/locations';
import type { ProductView } from '@/api/warehouse/products';
import { useAddStocktakeLineMutation, type Stocktake } from '@/api/warehouse/stocktakes';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';
import { Field } from '@/components/forms/FormField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { ProductPicker } from '../products/ProductPicker';
import { useWarehouseError } from '../shared/errors';

export interface AddStocktakeLineDialogProps {
  stocktake: Pick<Stocktake, 'id' | 'number' | 'warehouseCode' | 'zoneId'>;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** Largest value the API takes (Java `int`). */
const MAX_INT = 2_147_483_647;

/**
 * DLG-325 Dodaj pozycję do spisu: a product that was found while counting but is not on the sheet (the system
 * thinks it is not there). Only while the stocktake is being counted; the counted quantity is at least 1.
 * 422 STOCKTAKE_INVALID = the sheet already has this product at this location (count that line instead).
 */
export function AddStocktakeLineDialog({ stocktake, open, onOpenChange }: AddStocktakeLineDialogProps) {
  const { t } = useTranslation();
  const mutation = useAddStocktakeLineMutation();
  const toError = useWarehouseError();
  const warehouses = useSellerWarehousesQuery();
  const warehouse = warehouses.data?.find(w => w.code === stocktake.warehouseCode);
  const locations = useLocationsQuery(warehouse?.id);
  const [product, setProduct] = React.useState<ProductView | null>(null);
  const [locationId, setLocationId] = React.useState('');
  const [counted, setCounted] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setProduct(null);
    setLocationId('');
    setCounted('');
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open]);

  // a stocktake of one zone takes only the locations of that zone (the server refuses the others)
  const options = (locations.data ?? []).filter(
    l => l.active && (!stocktake.zoneId || l.zoneId === stocktake.zoneId)
  );
  // a single location (the default one on a plan without shelves) needs no choice
  const location = locationId || (options.length === 1 ? options[0]!.id : '');
  const quantity = /^\d+$/.test(counted.trim()) ? Number(counted.trim()) : null;
  const errors = {
    product: !product,
    location: !location,
    counted: quantity === null || quantity < 1 || quantity > MAX_INT,
  };
  // 422 STOCKTAKE_INVALID has several causes; only the field violation "already on the sheet" is a duplicate
  const duplicate =
    isApiError(mutation.error) &&
    mutation.error.code === 'STOCKTAKE_INVALID' &&
    mutation.error.errors.some(e => e.field === 'productId' && e.message === 'already on the sheet');
  const outsideZone =
    isApiError(mutation.error) &&
    mutation.error.errors.some(e => e.field === 'locationId' && e.message === 'outside zone');
  const mapped = duplicate ? null : toError(mutation.error);
  const stocktakeDetail =
    isApiError(mutation.error) && mutation.error.code === 'STOCKTAKE_INVALID' ? mutation.error.detail : '';
  // any 422 of this code that is not a duplicate: say what the server said (the zone case has its own copy)
  const rejection = mapped
    ? outsideZone
      ? { ...mapped, description: t('warehouse.stocktake.addLine.outsideZone') }
      : stocktakeDetail
        ? { ...mapped, description: stocktakeDetail }
        : mapped
    : null;

  const submit = () => {
    setSubmitted(true);
    if (Object.values(errors).some(Boolean)) return;
    mutation.mutate(
      { id: stocktake.id, productId: product!.id, locationId: location, counted: quantity! },
      {
        onSuccess: () => {
          toast.success(t('warehouse.stocktake.addLine.done', { product: product!.name }));
          onOpenChange(false);
        },
      }
    );
  };

  const required = t('warehouse.stocktake.addLine.required');
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('warehouse.stocktake.addLine.title')}
      description={t('warehouse.stocktake.addLine.description', { number: stocktake.number })}
      submitLabel={
        <>
          <Plus aria-hidden />
          {t('warehouse.stocktake.addLine.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={rejection}
    >
      <Field label={t('warehouse.stocktake.addLine.product')} required error={submitted && errors.product ? required : undefined}>
        <ProductPicker value={product} onChange={setProduct} aria-label={t('warehouse.stocktake.addLine.product')} />
      </Field>
      <Field
        label={t('warehouse.stocktake.addLine.location')}
        required
        error={submitted && errors.location ? required : undefined}
      >
        <Select value={location} onValueChange={setLocationId}>
          <SelectTrigger className='w-full min-w-0' aria-label={t('warehouse.stocktake.addLine.location')}>
            <SelectValue placeholder={t('warehouse.stocktake.addLine.locationPlaceholder')} />
          </SelectTrigger>
          <SelectContent>
            {options.map(l => (
              <SelectItem key={l.id} value={l.id}>
                {l.zoneCode ? `${l.code} · ${l.zoneCode}` : l.code}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field
        label={t('warehouse.stocktake.addLine.counted')}
        required
        hint={t('warehouse.stocktake.addLine.countedHint')}
        error={
          duplicate
            ? t('warehouse.stocktake.addLine.duplicate')
            : submitted && errors.counted
              ? t('warehouse.stocktake.addLine.countedInvalid')
              : undefined
        }
      >
        <Input
          inputMode='numeric'
          value={counted}
          onChange={e => setCounted(e.target.value)}
          aria-invalid={duplicate || (submitted && errors.counted)}
        />
      </Field>
    </FormDialog>
  );
}
