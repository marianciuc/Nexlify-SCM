import { Link } from '@tanstack/react-router';
import { BadgeCheck, ShoppingCart } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { activeOffers, bestOffer, lowestOfferPrice } from '@/api/catalog/offers-pricing';
import type { MasterProduct } from '@/api/catalog/offers-types';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Card } from '@/components/ui/card';
import { formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

export interface ProductTileProps {
  product: MasterProduct;
  /** "Najlepsza oferta" highlight (ring + chip) — the cheapest tile of the result set. */
  highlighted?: boolean;
  onAdd: (product: MasterProduct) => void;
}

/** SCR-102 grid tile (Figma `card ·`): status line, name, GTIN, od X zł netto, offers, availability, actions. */
export function ProductTile({ product, highlighted = false, onAdd }: ProductTileProps) {
  const { t } = useTranslation();
  const best = bestOffer(product);
  const offers = activeOffers(product);
  return (
    <Card
      data-slot='product-tile'
      className={cn('relative flex h-full flex-col gap-3 rounded-lg p-5 shadow-none', highlighted && 'border-2 border-ring p-[19px]')}
    >
      <div className='flex min-h-5 items-center'>
        {highlighted ? (
          <StatusChip tone='success' icon={BadgeCheck} label={t('buyer.catalogPage.bestOffer')} />
        ) : product.status === 'PROVISIONAL' ? (
          <StatusChip machine='masterProduct' status='PROVISIONAL' label={t('buyer.catalogPage.unverified')} />
        ) : (
          <span className='type-caption text-muted-foreground'>{t('buyer.catalogPage.verified')}</span>
        )}
      </div>
      <Link
        to='/buyer/catalog/$masterProductId'
        params={{ masterProductId: product.id }}
        className='type-body-strong text-foreground after:absolute after:inset-0 hover:underline focus-visible:outline-none'
      >
        {product.name}
      </Link>
      <p className='type-mono text-muted-foreground'>GTIN {product.gtin}</p>
      <KeyValueList
        density='compact'
        items={[
          {
            id: 'price',
            label: t('buyer.catalogPage.from'),
            value: best ? (
              <span className='type-heading-3 tabular-nums'>{t('buyer.catalogPage.netPrice', { price: formatMoney(lowestOfferPrice(best)) })}</span>
            ) : (
              '—'
            ),
          },
          { id: 'offers', label: t('buyer.catalogPage.offers'), value: t('buyer.catalogPage.sellers', { count: offers.length }) },
          {
            id: 'stock',
            label: t('buyer.catalogPage.availability'),
            value: product.warehouses > 0 ? t('buyer.catalogPage.warehouses', { count: product.warehouses }) : t('buyer.catalogPage.unavailable'),
          },
        ]}
      />
      <div className='relative z-10 mt-auto flex flex-wrap items-center justify-end gap-2'>
        <Link to='/buyer/catalog/$masterProductId' params={{ masterProductId: product.id }} className={buttonVariants({ variant: 'outline' })}>
          {t('buyer.catalogPage.details')}
        </Link>
        <Button
          type='button'
          disabled={!best}
          onClick={() => onAdd(product)}
          aria-label={t('buyer.catalogPage.addAria', { name: product.name })}
        >
          <ShoppingCart aria-hidden />
          {t('buyer.catalogPage.add')}
        </Button>
      </div>
    </Card>
  );
}
