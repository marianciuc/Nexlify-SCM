import { Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { marginPct } from '@/api/catalog/seller-pricing-math';
import { marginViolations, useSaveContractMutation } from '@/api/catalog/seller-pricing-queries';
import type { PriceContract } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import { SELLER_BUYERS } from '@/api/orders/sales-fixtures';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { Combobox } from '@/components/forms/Combobox';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney } from '@/lib/format';

import { pct, sellerErrorCopy, useCanSeeMoney } from '../common/sales';
import { fromIsoDay, toIsoDay } from '../pricing/format';

const parse = (v: string) => Number(v.replace(/\s|zł/g, '').replace(',', '.'));

/**
 * DLG-210 Umowa cenowa: buyer (company search), product, net price, minimum quantity, period, margin preview 💰.
 * From SCR-216 it edits the contract: the period, and the line of the chosen product (added when new).
 */
export function ContractDialog({ open, onOpenChange, contract }: { open: boolean; onOpenChange: (open: boolean) => void; contract: PriceContract | null }) {
  const { t } = useTranslation();
  const money = useCanSeeMoney();
  const offersQuery = useSellerOffersQuery();
  const save = useSaveContractMutation();
  const offers = React.useMemo(() => (offersQuery.data ?? []).filter((o) => o.status !== 'ARCHIVED'), [offersQuery.data]);
  const [buyer, setBuyer] = React.useState<string | undefined>();
  const [offerId, setOfferId] = React.useState<string>('');
  const [price, setPrice] = React.useState('');
  const [minQty, setMinQty] = React.useState(1);
  const [from, setFrom] = React.useState<Date | undefined>();
  const [to, setTo] = React.useState<Date | undefined>();
  const [touched, setTouched] = React.useState(false);
  const [error, setError] = React.useState<OperationError | null>(null);

  React.useEffect(() => {
    if (!open) return;
    const line = contract?.lines[0];
    setError(null);
    setTouched(false);
    setBuyer(contract?.buyer);
    setOfferId(line?.offerId ?? '');
    setPrice(line ? line.netPrice.replace('.', ',') : '');
    setMinQty(line?.minQty ?? 1);
    setFrom(contract ? fromIsoDay(contract.validFrom) : new Date());
    setTo(contract ? fromIsoDay(contract.validTo) : undefined);
  }, [open, contract]);

  const offer = offers.find((o) => o.id === offerId);
  const priceValue = parse(price);
  const margin = offer && priceValue > 0 ? marginPct(priceValue, offer.unitCost) : null;
  const required = t('supplier.sales.contract.required');

  const chooseOffer = (id: string) => {
    setOfferId(id);
    const existing = contract?.lines.find((l) => l.offerId === id);
    const o = offers.find((x) => x.id === id);
    if (existing) {
      setPrice(existing.netPrice.replace('.', ','));
      setMinQty(existing.minQty);
    } else if (o && !price) {
      setPrice(o.netPrice.replace('.', ','));
    }
  };

  const onSubmit = async () => {
    setTouched(true);
    if (!buyer || !offerId || !(priceValue > 0) || !from || !to) return;
    try {
      await save.mutateAsync({ id: contract?.id, buyer, offerId, netPrice: priceValue.toFixed(2), minQty, validFrom: toIsoDay(from), validTo: toIsoDay(to) });
      onOpenChange(false);
      toast.success(t('supplier.sales.contract.toast'));
    } catch (e) {
      const v = marginViolations(e)[0];
      setError(
        v
          ? { title: t('supplier.sales.apiErrors.MARGIN_BELOW_MIN.title'), description: t('supplier.sales.priceList.violation', { product: v.productName, margin: pct(v.marginPct), price: formatMoney(v.minPrice) }) }
          : sellerErrorCopy(t, e),
      );
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.contract.title')}
      description={contract ? t('supplier.sales.contract.editSubtitle', { number: contract.number }) : t('supplier.sales.contract.subtitle')}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('supplier.sales.contract.submit')}
        </>
      }
      submitting={save.isPending}
      error={error}
      onSubmit={() => void onSubmit()}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('supplier.sales.contract.buyer')} required error={touched && !buyer ? required : undefined}>
          <Combobox
            value={buyer}
            onChange={setBuyer}
            disabled={Boolean(contract)}
            placeholder={t('supplier.sales.contract.buyerPlaceholder')}
            searchPlaceholder={t('supplier.sales.contract.buyerSearch')}
            options={SELLER_BUYERS.map((b) => ({ value: b.name, label: b.legalName }))}
          />
        </Field>
        <Field id='dlg210-product' label={t('supplier.sales.contract.product')} required error={touched && !offerId ? required : undefined}>
          <Select value={offerId} onValueChange={chooseOffer}>
            <SelectTrigger id='dlg210-product' className='w-full'>
              <SelectValue placeholder={t('supplier.sales.contract.productPlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {offers.map((o) => (
                <SelectItem key={o.id} value={o.id}>
                  {o.productName}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('supplier.sales.contract.price')} required error={touched && !(priceValue > 0) ? t('supplier.sales.offer.price.invalid') : undefined}>
          <Input value={price} onChange={(e) => setPrice(e.target.value)} inputMode='decimal' suffix='zł' />
        </Field>
        <Field label={t('supplier.sales.contract.minQty')}>
          <NumberStepper value={minQty} onValueChange={setMinQty} min={1} unit={offer?.unit ?? 'szt.'} hint={offer?.unit ?? 'szt.'} />
        </Field>
        <Field label={t('supplier.sales.contract.from')} required error={touched && !from ? required : undefined}>
          <DatePicker mode='single' value={from} onChange={setFrom} />
        </Field>
        <Field label={t('supplier.sales.contract.to')} required error={touched && !to ? required : undefined}>
          <DatePicker mode='single' value={to} onChange={setTo} disabledDays={from ? { before: from } : undefined} />
        </Field>
      </div>
      {money && offer && margin !== null ? (
        <div className='flex flex-col gap-1'>
          <MarginMeter className='max-w-none' percent={margin} />
          <p className='type-caption text-muted-foreground'>{t('supplier.sales.contract.costNote', { cost: formatMoney(offer.unitCost) })}</p>
        </div>
      ) : null}
    </FormDialog>
  );
}
