import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ImageIcon, Layers, MessageSquarePlus, ShoppingCart } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { activeOffers, bestOffer, lowestOfferPrice } from '@/api/catalog/offers-pricing';
import { useMasterProductQuery } from '@/api/catalog/offers-queries';
import type { ProductOffer } from '@/api/catalog/offers-types';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { formatWindowDay } from '@/components/domain/orders/DeliveryWindowOption';
import { TierPriceTable } from '@/components/domain/orders/TierPriceTable';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { PriceSourceTag } from '@/components/money/PriceSourceTag';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { sellerLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Card } from '@/components/ui/card';
import { formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';

import { AddToCartDialog } from '../cart/AddToCartDialog';

const columnHelper = createColumnHelper<ProductOffer>();

export interface ProductScreenProps {
  masterProductId: string;
  /** Name of the merged product the visitor came from (S2, set by the 301 redirect). */
  mergedFrom?: string;
}

/** SCR-103 Karta produktu (84 SCR-103.01–05): offers of all sellers, tiers, parameters. */
export function ProductScreen({ masterProductId, mergedFrom }: ProductScreenProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useMasterProductQuery(masterProductId);
  const product = query.data;
  useCrumbLabel(product?.name);
  const [adding, setAdding] = React.useState<ProductOffer | null>(null);
  const [showTiers, setShowTiers] = React.useState(false);

  // S2: merged product → 301 to the reference card.
  React.useEffect(() => {
    if (product?.status === 'MERGED' && product.mergedIntoId) {
      void navigate({
        to: '/buyer/catalog/$masterProductId',
        params: { masterProductId: product.mergedIntoId },
        search: (prev: Record<string, unknown>) => ({ ...prev, merged: product.name }),
        replace: true,
      });
    }
  }, [navigate, product]);

  const offers = product ? activeOffers(product) : [];
  const best = product ? bestOffer(product) : undefined;

  const columns = React.useMemo<DataTableColumn<ProductOffer>[]>(
    () => [
      columnHelper.accessor((o) => o.seller.name, {
        id: 'seller',
        header: t('buyer.product.offersTable.seller'),
        meta: { label: t('buyer.product.offersTable.seller'), mobile: 'title' },
        cell: ({ row }) => (
          <span className='flex min-w-0 items-center gap-2'>
            <TextCell className='min-w-0 truncate' title={row.original.seller.name}>
              {row.original.seller.name}
            </TextCell>
            <TierBadge scale='seller' level={sellerLevel(row.original.seller.score)} value={formatNumber(row.original.seller.score)} className='hidden 2xl:inline-flex' />
          </span>
        ),
      }),
      columnHelper.display({
        id: 'price',
        header: t('buyer.product.offersTable.price'),
        meta: { type: 'number', label: t('buyer.product.offersTable.price'), mobile: 'trailing' },
        cell: ({ row }) => <NumberCell>{formatMoney(lowestOfferPrice(row.original))}</NumberCell>,
      }),
      columnHelper.display({
        id: 'source',
        header: t('buyer.product.offersTable.source'),
        meta: { label: t('buyer.product.offersTable.source') },
        cell: ({ row }) => {
          const o = row.original;
          const top = o.tiers[o.tiers.length - 1]!;
          return (
            <PriceSourceTag
              source={o.priceSource}
              detail={o.tiers.length > 1 ? t('buyer.product.tierFrom', { qty: formatQuantity(top.minQty, o.unit) }) : undefined}
            />
          );
        },
      }),
      columnHelper.accessor('stock', {
        header: t('buyer.product.offersTable.stock'),
        meta: { type: 'number', label: t('buyer.product.offersTable.stock') },
        cell: (info) => <NumberCell>{formatQuantity(info.getValue(), info.row.original.unit)}</NumberCell>,
      }),
      columnHelper.accessor('deliveryFrom', {
        header: t('buyer.product.offersTable.delivery'),
        meta: { label: t('buyer.product.offersTable.delivery') },
        cell: (info) => <TextCell>{formatWindowDay(info.getValue())}</TextCell>,
      }),
      columnHelper.display({
        id: 'actions',
        header: '',
        meta: { type: 'actions', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            label={row.original.seller.name}
            actions={[{ label: t('buyer.product.addFromSeller'), icon: ShoppingCart, onSelect: () => setAdding(row.original) }]}
          />
        ),
      }),
    ],
    [t]
  );

  const back = (
    <BackLink to='/buyer/catalog' variant='link'>{t('buyer.product.back')}</BackLink>
  );

  if (query.isError) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <div className='flex flex-col gap-6'>
        {back}
        <StateFrame
          type={notFound ? 'notFound' : 'error'}
          title={notFound ? t('buyer.product.notFound') : undefined}
          onRetry={notFound ? undefined : () => void query.refetch()}
          onBack={() => void navigate({ to: '/buyer/catalog' })}
        />
      </div>
    );
  }

  if (query.isPending || !product || product.status === 'MERGED') {
    return (
      <div className='flex flex-col gap-6'>
        {back}
        <StateFrame type='loading' loadingPreset='card' loadingCount={2} />
      </div>
    );
  }

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        eyebrow={back}
        title={product.name}
        subtitle={`GTIN ${product.gtin} · ${product.categoryPath.join(' › ')}`}
      />
      {mergedFrom ? (
        <Notice align='center' tone='info' title={t('buyer.product.merged.title')} description={t('buyer.product.merged.description', { name: product.name, from: mergedFrom })} />
      ) : null}
      {product.status === 'PROVISIONAL' ? (
        <Notice align='center' tone='info' title={t('buyer.product.provisional.title')} description={t('buyer.product.provisional.description')} />
      ) : null}
      {offers.length === 0 ? (
        <StateFrame
          type='empty'
          title={t('buyer.product.noOffers.title')}
          description={t('buyer.product.noOffers.description')}
          actions={
            <Link to='/buyer/requests/new' className={buttonVariants()}>
              <MessageSquarePlus aria-hidden />
              {t('buyer.product.noOffers.ask')}
            </Link>
          }
        />
      ) : (
        <div className='grid items-start gap-6 lg:grid-cols-[minmax(0,5fr)_minmax(0,9fr)]'>
          <div className='flex min-w-0 flex-col gap-6'>
            <Card className='items-center justify-center gap-3 rounded-xl px-6 py-16 text-center shadow-xs'>
              <span className='flex size-12 items-center justify-center rounded-full bg-muted text-muted-foreground'>
                <ImageIcon aria-hidden className='size-5' />
              </span>
              <p className='type-heading-3'>{t('buyer.product.photo.title')}</p>
              <p className='type-body text-muted-foreground'>{t('buyer.product.photo.description', { count: product.photos })}</p>
            </Card>
            <Section title={t('buyer.product.params')}>
              <KeyValueList items={product.params.map((p) => ({ id: p.label, label: p.label, value: p.value }))} />
            </Section>
          </div>
          <div className='flex min-w-0 flex-col gap-4'>
            <Section title={t('buyer.product.offersTitle', { count: offers.length })}>
              <div className='flex flex-col gap-4'>
                <DataTable
                  label={t('buyer.product.offersTitle', { count: offers.length })}
                  columns={columns}
                  data={offers}
                  getRowId={(o) => o.id}
                  density='compact'
                />
                <InfoNote>{t('buyer.product.priorityHint')}</InfoNote>
              </div>
            </Section>
            {showTiers ? (
              <Section title={t('buyer.product.tiersTitle')}>
                <div className='grid gap-4 sm:grid-cols-2'>
                  {offers
                    .filter((o) => o.tiers.length > 1)
                    .map((o) => (
                      <div key={o.id} className='flex flex-col gap-2'>
                        <p className='type-body-strong'>{o.seller.name}</p>
                        <TierPriceTable tiers={o.tiers} unit={o.unit} />
                      </div>
                    ))}
                </div>
              </Section>
            ) : null}
            <div className='flex flex-wrap gap-2'>
              <Button variant='outline' aria-expanded={showTiers} onClick={() => setShowTiers((v) => !v)}>
                <Layers aria-hidden />
                {showTiers ? t('buyer.product.hideTiers') : t('buyer.product.showTiers')}
              </Button>
              {best ? (
                <Button onClick={() => setAdding(best)}>
                  <ShoppingCart aria-hidden />
                  {t('buyer.catalogPage.add')}
                </Button>
              ) : null}
            </div>
          </div>
        </div>
      )}
      <AddToCartDialog open={Boolean(adding)} onOpenChange={(o) => !o && setAdding(null)} product={product} offer={adding} />
    </div>
  );
}
