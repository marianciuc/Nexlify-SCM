import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowLeft, ArrowRight, Gavel, Pencil, ShieldCheck, ShoppingCart, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { gross23, lineNet, sumMoney, vat23 } from '@/api/catalog/offers-pricing';
import { useOffersByIdQuery } from '@/api/catalog/offers-queries';
import type { ProductOffer } from '@/api/catalog/offers-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatDayMonth, formatMoney, formatNumber, formatQuantity } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';
import { groupCartBySeller, useCartStore, type CartItem, type SellerCartGroup } from '@/service/cart/cart-store';

import { TotalsList } from '../shared/TotalsList';

import { AddToCartDialog } from './AddToCartDialog';

const columnHelper = createColumnHelper<CartItem>();

/** SCR-104 Koszyk (84 SCR-104.01–05): lines grouped by seller (one order each), sticky summary. */
export function CartScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const items = useCartStore((s) => s.items);
  const removeItem = useCartStore((s) => s.removeItem);
  const restoreItem = useCartStore((s) => s.restoreItem);
  const offersQuery = useOffersByIdQuery(items.map((i) => i.offerId));
  const [editing, setEditing] = React.useState<CartItem | null>(null);

  const offers = React.useMemo(() => new Map((offersQuery.data ?? []).map((o) => [o.id, o])), [offersQuery.data]);
  const unavailable = items.filter((i) => {
    const offer = offers.get(i.offerId);
    return offer ? offer.status !== 'ACTIVE' : false;
  });
  const priceChanges = items.filter((i) => i.previousUnitPrice && i.previousUnitPrice !== i.unitPrice);
  const groups = groupCartBySeller(items);
  const goodsNet = sumMoney(items.map((i) => lineNet(i.unitPrice, i.quantity)));

  // Columns stay stable (an open row menu must not remount when offers arrive); cells read the latest data here.
  const latest = React.useRef({ offers, items });
  latest.current = { offers, items };

  const remove = (item: CartItem) => {
    const index = latest.current.items.findIndex((i) => i.offerId === item.offerId);
    removeItem(item.offerId);
    toast.undo(t('buyer.basket.removed'), { description: item.productName, onUndo: () => restoreItem(item, index) });
  };

  const columns = React.useMemo<DataTableColumn<CartItem>[]>(
    () => [
      columnHelper.accessor('productName', {
        header: t('buyer.basket.table.product'),
        meta: { label: t('buyer.basket.table.product'), mobile: 'title' },
        cell: ({ row }) => {
          const off = latest.current.offers.get(row.original.offerId);
          return (
            <span className='flex min-w-0 items-center gap-2'>
              <TextCell className='min-w-0'>{row.original.productName}</TextCell>
              {off && off.status !== 'ACTIVE' ? <StatusChip machine='offer' status={off.status} label={t('buyer.basket.unavailableChip')} /> : null}
            </span>
          );
        },
      }),
      columnHelper.accessor('quantity', {
        header: t('buyer.basket.table.quantity'),
        meta: { label: t('buyer.basket.table.quantity'), width: '120px' },
        cell: (info) => <TextCell>{formatQuantity(info.getValue(), info.row.original.unit)}</TextCell>,
      }),
      columnHelper.accessor('unitPrice', {
        header: t('buyer.basket.table.unitPrice'),
        meta: { type: 'number', label: t('buyer.basket.table.unitPrice'), width: '120px' },
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
      }),
      columnHelper.display({
        id: 'net',
        header: t('buyer.basket.table.net'),
        meta: { type: 'number', label: t('buyer.basket.table.net'), mobile: 'trailing', width: '140px' },
        cell: ({ row }) => <NumberCell className='font-semibold'>{formatMoney(lineNet(row.original.unitPrice, row.original.quantity))}</NumberCell>,
      }),
      columnHelper.display({
        id: 'actions',
        header: '',
        meta: { type: 'actions', mobile: 'hidden', width: '56px' },
        cell: ({ row }) => (
          <ActionsCell
            label={row.original.productName}
            actions={[
              { label: t('buyer.basket.changeQty'), icon: Pencil, onSelect: () => setEditing(row.original), disabled: !latest.current.offers.get(row.original.offerId) },
              { label: t('buyer.basket.remove'), icon: Trash2, destructive: true, separated: true, onSelect: () => remove(row.original) },
            ]}
          />
        ),
      }),
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, offersQuery.isSuccess]
  );

  const header = (
    <PageHeader
      type='list'
      title={t('buyer.basket.title')}
      subtitle={t('buyer.basket.subtitle', { count: items.length, sellers: groups.length })}
      actions={
        <>
          <Link to='/buyer/requests/new' className={buttonVariants({ variant: 'outline' })}>
            <Gavel aria-hidden />
            {t('buyer.basket.toRfq')}
          </Link>
          <Link to='/buyer/catalog' className={buttonVariants({ variant: 'ghost' })}>
            <ArrowLeft aria-hidden />
            {t('buyer.basket.continue')}
          </Link>
        </>
      }
    />
  );

  if (items.length === 0) {
    return (
      <div className='flex min-w-0 flex-col gap-6'>
        {header}
        <StateFrame
          type='empty'
          icon={ShoppingCart}
          title={t('buyer.basket.empty.title')}
          description={t('buyer.basket.empty.description')}
          actions={
            <Link to='/buyer/catalog' className={buttonVariants()}>
              {t('buyer.basket.empty.cta')}
            </Link>
          }
        />
      </div>
    );
  }

  const editingOffer: ProductOffer | null = editing ? offers.get(editing.offerId) ?? null : null;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      {header}
      {unavailable.length ? (
        <Notice align='center'
          tone='warning'
          title={t('buyer.basket.unavailable.title')}
          description={t('buyer.basket.unavailable.description', { seller: unavailable[0]!.sellerName })}
        />
      ) : null}
      {priceChanges.length ? (
        <Notice align='center'
          tone='warning'
          title={t('buyer.basket.priceChanged.title')}
          description={
            <>
              {priceChanges.map((i) => (
                <span key={i.offerId}>
                  {t('buyer.basket.priceChanged.line', {
                    name: i.productName,
                    from: formatMoney(i.previousUnitPrice),
                    to: formatMoney(i.unitPrice),
                    unit: i.unit,
                  })}
                </span>
              ))}
            </>
          }
        />
      ) : null}
      <DetailLayout
        stickyAside
        asideLabel={t('buyer.totals.summary')}
        aside={
          <Section title={t('buyer.totals.summary')}>
            <div className='flex flex-col gap-4'>
              <TotalsList
                rows={[
                  { id: 'lines', label: t('buyer.basket.linesCount', { count: items.length }), value: formatMoney(goodsNet) },
                  {
                    id: 'delivery',
                    label: t('buyer.totals.delivery'),
                    value: <span className='type-caption text-muted-foreground'>{t('buyer.basket.deliveryNextStep')}</span>,
                  },
                ]}
                totals={[
                  { id: 'net', label: t('buyer.totals.net'), value: formatMoney(goodsNet) },
                  { id: 'vat', label: t('buyer.totals.vat'), value: formatMoney(vat23(goodsNet)) },
                  { id: 'gross', label: t('buyer.totals.gross'), value: formatMoney(gross23(goodsNet)) },
                ]}
              />
              <Button className='self-start' disabled={unavailable.length > 0} onClick={() => void navigate({ to: '/buyer/checkout' })}>
                <ArrowRight aria-hidden />
                {t('buyer.basket.toCheckout')}
              </Button>
              <InfoNote>{t('buyer.basket.reservationHint')}</InfoNote>
            </div>
          </Section>
        }
      >
        {groups.map((group) => (
          <SellerGroupSection key={group.sellerId} group={group} columns={columns} />
        ))}
      </DetailLayout>
      <AddToCartDialog
        open={Boolean(editing && editingOffer)}
        onOpenChange={(o) => !o && setEditing(null)}
        mode='update'
        product={editing ? { id: editing.masterProductId, name: editing.productName, gtin: editing.gtin } : null}
        offer={editingOffer}
        initialQuantity={editing?.quantity}
      />
    </div>
  );
}

function SellerGroupSection({ group, columns }: { group: SellerCartGroup; columns: DataTableColumn<CartItem>[] }) {
  const { t } = useTranslation();
  return (
    <Section
      title={group.sellerName}
      description={t('buyer.basket.sellerMeta', {
        city: group.sellerCity,
        score: formatNumber(group.sellerScore),
        date: formatDayMonth(group.deliveryFrom),
      })}
      actions={group.sellerVerified ? <StatusChip tone='success' icon={ShieldCheck} label={t('buyer.basket.verified')} /> : null}
    >
      <DataTable label={group.sellerName} columns={columns} data={group.items} getRowId={(i) => i.offerId} density='compact' />
    </Section>
  );
}
