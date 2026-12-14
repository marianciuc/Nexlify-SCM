import { Save } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { marginPct, MIN_MARGIN_PCT } from '@/api/catalog/seller-pricing-math';
import { useSaveOfferTiersMutation } from '@/api/catalog/seller-pricing-queries';
import type { SellerOffer } from '@/api/catalog/seller-types';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { TierPriceTableField, type PriceTier } from '@/components/domain/orders/TierPriceTable';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { formatMoney } from '@/lib/format';

import { sellerErrorCopy, useCanSeeMoney, type SellerErrorCopy } from '../common/sales';

type Values = { tiers: PriceTier[] };
const toNumber = (v: string | number) => Number(String(v).replace(',', '.'));

/** DLG-201 Progi cenowe: TierPriceTable Edit, lowest-tier margin preview; 422 TIERS_NOT_MONOTONIC. */
export function TierEditDialog({ open, onOpenChange, offer }: { open: boolean; onOpenChange: (open: boolean) => void; offer: SellerOffer }) {
  const { t } = useTranslation();
  const money = useCanSeeMoney();
  const save = useSaveOfferTiersMutation();
  const [error, setError] = React.useState<SellerErrorCopy | null>(null);
  const form = useForm<Values>({ defaultValues: { tiers: offer.tiers }, mode: 'onChange' });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset({ tiers: offer.tiers.map((tier) => ({ ...tier })) });
    }
  }, [open, form, offer.tiers]);

  const tiers = useWatch({ control: form.control, name: 'tiers' }) ?? [];
  const lowest = tiers.reduce<number | null>((low, tier) => {
    const p = toNumber(tier.unitPrice);
    return Number.isFinite(p) && p > 0 && (low === null || p < low) ? p : low;
  }, null);
  const lowestMargin = lowest !== null ? marginPct(lowest, offer.unitCost) : null;

  const onValid = async (values: Values) => {
    try {
      await save.mutateAsync({ offerId: offer.id, tiers: values.tiers.map((tier) => ({ minQty: Number(tier.minQty), unitPrice: String(tier.unitPrice).replace(',', '.') })) });
      onOpenChange(false);
      toast.success(t('supplier.sales.tiers.toast'));
    } catch (e) {
      setError(sellerErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.tiers.title')}
      description={t('supplier.sales.tiers.subtitle', { product: offer.productName, price: formatMoney(offer.netPrice) })}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('supplier.sales.tiers.submit')}
        </>
      }
      submitting={save.isPending}
      error={error ? { title: error.title, description: error.description } : null}
      onSubmit={form.handleSubmit(onValid, () =>
        // The table blocks submit while a rule fails — show it like the API's 422 (Figma DLG-201 error frame).
        setError({ code: 'TIERS_NOT_MONOTONIC', title: t('supplier.sales.apiErrors.TIERS_NOT_MONOTONIC.title'), description: t('supplier.sales.apiErrors.TIERS_NOT_MONOTONIC.text') }),
      )}
    >
      <TierPriceTableField control={form.control} name='tiers' unit={offer.unit} className='max-w-none' />
      {money && lowestMargin !== null ? (
        <div className='flex flex-col gap-1'>
          <MarginMeter percent={lowestMargin} label={t('supplier.sales.tiers.lowestMargin')} />
          <p className='type-caption text-muted-foreground'>{t('supplier.sales.tiers.costNote', { cost: formatMoney(offer.unitCost), min: MIN_MARGIN_PCT })}</p>
        </div>
      ) : null}
    </FormDialog>
  );
}
