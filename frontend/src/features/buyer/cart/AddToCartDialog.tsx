import { CircleAlert, ShoppingCart } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { gross23, lineNet, nearestAllowedQuantity, quantityAllowed, tierFor, vat23 } from '@/api/catalog/offers-pricing';
import type { MasterProduct, ProductOffer } from '@/api/catalog/offers-types';
import { TierPriceTable } from '@/components/domain/orders/TierPriceTable';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { PriceSourceTag } from '@/components/money/PriceSourceTag';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import { Separator } from '@/components/ui/separator';
import { formatDate, formatMoney, formatNumber } from '@/lib/format';
import { useCartStore, type CartItem } from '@/service/cart/cart-store';

import { TotalsList } from '../shared/TotalsList';

/** Default quantity: the best tier threshold on the MOQ grid (Figma: 400 szt. at "próg 400+"). */
export function defaultQuantity(offer: ProductOffer): number {
  const top = offer.tiers[offer.tiers.length - 1]!.minQty;
  const q = Math.max(offer.moq, top);
  return quantityAllowed(offer, q) ? q : offer.moq + Math.ceil((q - offer.moq) / offer.step) * offer.step;
}

export function cartItemFrom(product: Pick<MasterProduct, 'id' | 'name' | 'gtin'>, offer: ProductOffer, quantity: number): CartItem {
  return {
    offerId: offer.id,
    masterProductId: product.id,
    productName: product.name,
    gtin: product.gtin,
    sellerId: offer.seller.id,
    sellerName: offer.seller.name,
    sellerCity: offer.seller.city,
    sellerScore: offer.seller.score,
    sellerVerified: offer.seller.verified,
    unitPrice: tierFor(offer.tiers, quantity).unitPrice,
    priceSource: offer.tiers.length > 1 ? 'prog' : offer.priceSource,
    quantity,
    moq: offer.moq,
    step: offer.step,
    unit: offer.unit,
    deliveryFrom: offer.deliveryFrom,
  };
}

export interface AddToCartDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  product: Pick<MasterProduct, 'id' | 'name' | 'gtin'> | null;
  offer: ProductOffer | null;
  /** `update` = SCR-104.01 "Zmień ilość" on an existing cart line. */
  mode?: 'add' | 'update';
  initialQuantity?: number;
}

/** DLG-101 Dodaj do koszyka: quantity stepper with MOQ / multiple, tier price, totals (X: OFFER_QTY_RULE). */
export function AddToCartDialog({ open, onOpenChange, product, offer, mode = 'add', initialQuantity }: AddToCartDialogProps) {
  const { t } = useTranslation();
  const addItem = useCartStore((s) => s.addItem);
  const [quantity, setQuantity] = React.useState(0);
  const [ruleError, setRuleError] = React.useState(false);

  React.useEffect(() => {
    if (open && offer) {
      setQuantity(initialQuantity ?? defaultQuantity(offer));
      setRuleError(false);
    }
  }, [open, offer, initialQuantity]);

  if (!product || !offer) return null;

  const tier = tierFor(offer.tiers, quantity || offer.moq);
  const net = lineNet(tier.unitPrice, quantity || 0);
  const nearest = nearestAllowedQuantity(offer, quantity);
  const tierLabel =
    offer.tiers.length > 1 ? t('buyer.addToCart.unitPriceTier', { qty: formatNumber(tier.minQty) }) : t('buyer.addToCart.unitPrice');

  const submit = () => {
    if (!quantityAllowed(offer, quantity)) {
      setRuleError(true);
      return;
    }
    addItem(cartItemFrom(product, offer, quantity));
    onOpenChange(false);
    toast.success(mode === 'update' ? t('buyer.addToCart.toastUpdated') : t('buyer.addToCart.toastAdded'), {
      description: t('buyer.addToCart.toastDescription', { qty: formatNumber(quantity), unit: offer.unit, name: product.name }),
    });
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={mode === 'update' ? t('buyer.addToCart.titleUpdate') : t('buyer.addToCart.title')}
      description={t('buyer.addToCart.subtitle', { name: product.name, seller: offer.seller.name })}
      submitLabel={
        <>
          <ShoppingCart aria-hidden />
          {mode === 'update' ? t('buyer.addToCart.submitUpdate') : t('buyer.addToCart.submit')}
        </>
      }
      onSubmit={submit}
    >
      {ruleError ? (
        <Alert tone='danger' layout='inline' role='alert'>
          <CircleAlert aria-hidden />
          <AlertTitle className='line-clamp-none'>
            {t('buyer.errors.OFFER_QTY_RULE.short', { moq: formatNumber(offer.moq), step: formatNumber(offer.step) })}
          </AlertTitle>
          <AlertDescription className='type-mono'>OFFER_QTY_RULE</AlertDescription>
          <AlertAction>
            <Button
              type='button'
              size='sm'
              variant='outline'
              onClick={() => {
                setQuantity(nearest);
                setRuleError(false);
              }}
            >
              {t('buyer.addToCart.setNearest', { qty: formatNumber(nearest) })}
            </Button>
          </AlertAction>
        </Alert>
      ) : null}
      <div className='grid gap-6 sm:grid-cols-2'>
        <div className='flex flex-col gap-2'>
          <Label htmlFor='dlg101-qty' className='type-body-strong'>
            {t('buyer.addToCart.quantity', { unit: offer.unit })}
          </Label>
          <NumberStepper
            id='dlg101-qty'
            value={quantity}
            onValueChange={(v) => {
              setQuantity(v);
              setRuleError(false);
            }}
            min={offer.moq}
            step={offer.step}
            max={offer.stock}
            unit={offer.unit}
            hint={t('buyer.addToCart.rule', { moq: formatNumber(offer.moq), step: formatNumber(offer.step) })}
          />
        </div>
        <KeyValueList
          items={[
            { id: 'price', label: tierLabel, value: formatMoney(tier.unitPrice) },
            { id: 'source', label: t('buyer.addToCart.priceSource'), value: <PriceSourceTag source={offer.tiers.length > 1 ? 'prog' : offer.priceSource} /> },
            { id: 'delivery', label: t('buyer.addToCart.deliveryFrom'), value: formatDate(offer.deliveryFrom) },
          ]}
        />
      </div>
      {offer.tiers.length > 1 ? <TierPriceTable tiers={offer.tiers} unit={offer.unit} /> : null}
      <Separator />
      <TotalsList
        rows={[]}
        totals={[
          { id: 'net', label: t('buyer.totals.net'), value: formatMoney(net) },
          { id: 'vat', label: t('buyer.totals.vat'), value: formatMoney(vat23(net)) },
          { id: 'gross', label: t('buyer.totals.gross'), value: formatMoney(gross23(net)) },
        ]}
        emphasizeFirst
      />
    </FormDialog>
  );
}
