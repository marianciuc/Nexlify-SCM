import { Plus, ShieldQuestion } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { PriceSourceTag, type PriceSource } from '@/components/money/PriceSourceTag';
import { StatusChip } from '@/components/status/StatusChip';
import { sellerLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import { formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { cn } from '@/lib/utils';

/**
 * Figma `OfferRow` (18:2487) `State`. `Hover` is the CSS hover state — pass it only to force the look
 * (gallery). `Provisional` = product awaiting moderation, `Inactive` = offer paused / out of stock.
 */
export type OfferRowState = 'Default' | 'Hover' | 'Provisional' | 'Inactive';

export interface OfferRowProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  state?: OfferRowState;
  /** Optional product line above the seller (search results / cart suggestions; omitted on the product card). */
  product?: React.ReactNode;
  sellerName: React.ReactNode;
  /** Seller reliability S_s (0–100) → TierBadge `seller`. */
  sellerScore?: number;
  /** Content of the ⓘ popover of the seller badge (RiskFactorList). */
  sellerExplanation?: React.ReactNode;
  /** Ship-from city (`Łódź`). */
  shipFrom?: string;
  /** Completed orders of the seller (`418 zamówień`). */
  ordersCount?: number;
  priceSource: PriceSource;
  /** Popover detail of the price source (contract number, validity). */
  priceSourceDetail?: React.ReactNode;
  /** Net unit price, API decimal string. */
  unitPrice: string;
  unit?: string;
  /** Next quantity tier: `od 50 szt. 21,90 zł`. */
  nextTier?: { minQty: number; unitPrice: string };
  /** Minimum order quantity; shown when > 1. */
  moq?: number;
  /** Available stock; `null` hides the number. Ignored for `Inactive` ("Niedostępna"). */
  stock?: number | null;
  /** Delivery ETA text (`dostawa jutro`). */
  eta?: React.ReactNode;
  /** "Dodaj do koszyka" slot — replaces the default button (e.g. a NumberStepper + button). */
  action?: React.ReactNode;
  /** Default action handler (outline `Dodaj`, aria-label "Dodaj do koszyka — {seller}"). */
  onAdd?: () => void;
}

/** Seller offer on the product card (SCR-103): seller + rating, price with source and tiers, stock, ETA, add to cart. */
export function OfferRow({
  state = 'Default',
  product,
  sellerName,
  sellerScore,
  sellerExplanation,
  shipFrom,
  ordersCount,
  priceSource,
  priceSourceDetail,
  unitPrice,
  unit = 'szt.',
  nextTier,
  moq,
  stock,
  eta,
  action,
  onAdd,
  className,
  ...props
}: OfferRowProps) {
  const { t } = useTranslation();
  const inactive = state === 'Inactive';
  const sellerText = typeof sellerName === 'string' ? sellerName : undefined;

  const meta = [
    shipFrom ? t('domain.offerRow.shipFrom', { city: shipFrom }) : null,
    ordersCount !== undefined ? t('domain.offerRow.orders', { count: ordersCount, formatted: formatNumber(ordersCount) }) : null,
  ].filter(Boolean);

  const priceMeta = [
    t('domain.offerRow.perUnit', { unit }),
    nextTier ? t('domain.offerRow.nextTier', { qty: formatQuantity(nextTier.minQty, unit), price: formatMoney(nextTier.unitPrice) }) : null,
    moq && moq > 1 ? t('domain.offerRow.moq', { qty: formatQuantity(moq, unit) }) : null,
  ].filter(Boolean);

  return (
    <div
      data-slot='offer-row'
      data-state={state}
      aria-disabled={inactive || undefined}
      className={cn(
        'flex flex-wrap items-center gap-x-4 gap-y-2 border-b border-border bg-card px-4 py-3 transition-colors md:flex-nowrap',
        inactive ? 'opacity-60' : 'hover:bg-muted',
        state === 'Hover' && 'bg-muted',
        className
      )}
      {...props}
    >
      <div className='flex min-w-0 flex-1 basis-60 flex-col gap-0.5'>
        {product ? <span className='type-caption text-muted-foreground truncate'>{product}</span> : null}
        <div className='flex min-w-0 flex-wrap items-center gap-1.5'>
          <span className='type-body-strong text-foreground truncate'>{sellerName}</span>
          {sellerScore !== undefined ? (
            <TierBadge
              scale='seller'
              level={sellerLevel(sellerScore)}
              value={formatNumber(sellerScore, { maximumFractionDigits: 0 })}
              explanation={sellerExplanation}
            />
          ) : null}
        </div>
        {meta.length ? <span className='type-caption text-muted-foreground'>{meta.join(' · ')}</span> : null}
      </div>

      {state === 'Provisional' ? (
        <StatusChip tone='warning' icon={ShieldQuestion} label={t('domain.offerRow.provisional')} />
      ) : null}

      <div className='flex shrink-0 flex-col items-end gap-0.5 text-right'>
        <div className='flex items-center gap-1.5'>
          <PriceSourceTag source={priceSource} detail={priceSourceDetail} />
          <span className='type-body-strong tabular-nums text-foreground'>{formatMoney(unitPrice)}</span>
        </div>
        <span className='type-caption text-muted-foreground'>{priceMeta.join(' · ')}</span>
      </div>

      <div className={cn('flex w-[110px] shrink-0 flex-col items-end gap-0.5 text-right', inactive && 'text-muted-foreground')}>
        <span className={cn('type-body tabular-nums', !inactive && 'text-foreground')}>
          {inactive ? t('domain.offerRow.unavailable') : stock !== undefined && stock !== null ? formatQuantity(stock, unit) : null}
        </span>
        {eta ? <span className={cn('type-caption', !inactive && 'text-muted-foreground')}>{eta}</span> : null}
      </div>

      <div className='shrink-0'>
        {action ?? (
          <Button
            type='button'
            variant='outline'
            size='sm'
            disabled={inactive}
            onClick={onAdd}
            aria-label={sellerText ? t('domain.offerRow.addToCartFrom', { seller: sellerText }) : t('domain.offerRow.addToCart')}
            className='type-body-strong'
          >
            <Plus aria-hidden='true' />
            {t('domain.offerRow.add')}
          </Button>
        )}
      </div>
    </div>
  );
}

OfferRow.displayName = 'OfferRow';
