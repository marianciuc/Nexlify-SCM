import { Plus, Save, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { marginPct } from '@/api/catalog/seller-pricing-math';
import { marginViolations, useSavePriceListMutation } from '@/api/catalog/seller-pricing-queries';
import type { PriceList, PriceListItem } from '@/api/catalog/seller-pricing-types';
import { useSellerOffersQuery } from '@/api/catalog/seller-queries';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { Combobox } from '@/components/forms/Combobox';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { FormDialog, type OperationError } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';

import { useSellerBuyers } from '../common/buyers';
import { MarginChip, pct, sellerErrorCopy, useCanSeeMoney } from '../common/sales';


const parse = (v: string) => Number(v.replace(/\s/g, '').replace(',', '.'));

/** DLG-204 Cennik: name, buyers, period, items (offer, price, margin 💰); 422 MARGIN_BELOW_MIN per line (X1). */
export function PriceListDialog({ open, onOpenChange, list }: { open: boolean; onOpenChange: (open: boolean) => void; list: PriceList | null }) {
  const { t } = useTranslation();
  const money = useCanSeeMoney();
  const offersQuery = useSellerOffersQuery();
  const sellerBuyers = useSellerBuyers();
  const save = useSavePriceListMutation();
  const offers = React.useMemo(() => (offersQuery.data ?? []).filter((o) => o.status !== 'ARCHIVED'), [offersQuery.data]);
  const [name, setName] = React.useState('');
  const [buyers, setBuyers] = React.useState<string[]>([]);
  const [from, setFrom] = React.useState<Date | undefined>();
  const [to, setTo] = React.useState<Date | undefined>();
  const [items, setItems] = React.useState<Array<{ offerId: string; price: string }>>([]);
  const [error, setError] = React.useState<OperationError | null>(null);
  const [touched, setTouched] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setError(null);
    setTouched(false);
    setName(list?.name ?? '');
    setBuyers(list?.buyers ?? []);
    setFrom(list ? fromIsoDay(list.validFrom) : new Date());
    setTo(list?.validTo ? fromIsoDay(list.validTo) : undefined);
    setItems((list?.items ?? []).map((i) => ({ offerId: i.offerId, price: i.netPrice.replace('.', ',') })));
  }, [open, list]);

  type Item = { offerId: string; price: string };
  const columns = React.useMemo<DataTableColumn<Item>[]>(() => {
    const cols: DataTableColumn<Item>[] = [
      {
        id: 'offer',
        header: t('supplier.sales.priceList.offer'),
        meta: { label: t('supplier.sales.priceList.offer'), mobile: 'title' },
        cell: ({ row }) => <span className='line-clamp-1'>{offers.find((o) => o.id === row.original.offerId)?.productName ?? row.original.offerId}</span>,
      },
      {
        id: 'base',
        header: t('supplier.sales.priceList.basePrice'),
        meta: { label: t('supplier.sales.priceList.basePrice'), type: 'number', width: '110px' },
        cell: ({ row }) => {
          const offer = offers.find((o) => o.id === row.original.offerId);
          return offer ? formatMoney(offer.netPrice) : '—';
        },
      },
      {
        id: 'price',
        header: t('supplier.sales.priceList.listPrice'),
        meta: { label: t('supplier.sales.priceList.listPrice'), width: '140px' },
        cell: ({ row }) => {
          const offer = offers.find((o) => o.id === row.original.offerId);
          return (
            <Input
              aria-label={t('supplier.sales.priceList.priceFor', { product: offer?.productName ?? '' })}
              value={row.original.price}
              inputMode='decimal'
              suffix='zł'
              className='text-right'
              aria-invalid={!(parse(row.original.price) > 0) || undefined}
              onChange={(e) => setItems((prev) => prev.map((p) => (p.offerId === row.original.offerId ? { ...p, price: e.target.value } : p)))}
            />
          );
        },
      },
    ];
    if (money) {
      cols.push({
        id: 'margin',
        header: t('supplier.sales.priceList.margin'),
        meta: { label: t('supplier.sales.priceList.margin'), width: '100px' },
        cell: ({ row }) => {
          const offer = offers.find((o) => o.id === row.original.offerId);
          const price = parse(row.original.price);
          return offer && price > 0 ? <MarginChip value={marginPct(price, offer.unitCost)} /> : '—';
        },
      });
    }
    cols.push({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '48px', mobile: 'hidden' },
      cell: ({ row }) => (
        <Button
          type='button'
          variant='ghost'
          size='icon-sm'
          aria-label={t('supplier.sales.priceList.remove', { product: offers.find((o) => o.id === row.original.offerId)?.productName ?? '' })}
          onClick={() => setItems((prev) => prev.filter((p) => p.offerId !== row.original.offerId))}
        >
          <Trash2 aria-hidden />
        </Button>
      ),
    });
    return cols;
  }, [t, offers, money]);

  const available = offers.filter((o) => !items.some((i) => i.offerId === o.id));
  const nameError = touched && !name.trim() ? t('supplier.sales.priceList.nameRequired') : undefined;

  const onSubmit = async () => {
    setTouched(true);
    if (!name.trim() || !from) return;
    const payload: PriceListItem[] = items.filter((i) => parse(i.price) > 0).map((i) => ({ offerId: i.offerId, netPrice: parse(i.price).toFixed(2) }));
    try {
      await save.mutateAsync({ id: list?.id, name: name.trim(), buyers, validFrom: toIsoDay(from), validTo: to ? toIsoDay(to) : null, draft: list?.draft ?? false, items: payload });
      onOpenChange(false);
      toast.success(t('supplier.sales.priceList.toast'));
    } catch (e) {
      const violations = marginViolations(e);
      setError(
        violations.length
          ? {
              title: t('supplier.sales.apiErrors.MARGIN_BELOW_MIN.title'),
              description: violations
                .map((v) => t('supplier.sales.priceList.violation', { product: v.productName, margin: pct(v.marginPct), price: formatMoney(v.minPrice) }))
                .join(' '),
            }
          : sellerErrorCopy(t, e),
      );
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('supplier.sales.priceList.title')}
      description={list ? t('supplier.sales.priceList.editSubtitle', { name: list.name }) : t('supplier.sales.priceList.subtitle')}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('supplier.sales.priceList.submit')}
        </>
      }
      submitting={save.isPending}
      error={error}
      onSubmit={() => void onSubmit()}
    >
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('supplier.sales.priceList.name')} required error={nameError}>
          <Input value={name} onChange={(e) => setName(e.target.value)} />
        </Field>
        <Field label={t('supplier.sales.priceList.buyers')} hint={buyers.length ? undefined : t('supplier.sales.priceList.buyersHint')}>
          <Combobox
            multiple
            value={buyers}
            onChange={setBuyers}
            placeholder={t('supplier.sales.pricing.allBuyers')}
            options={sellerBuyers.map((b) => ({ value: b.name, label: b.name }))}
          />
        </Field>
        <Field label={t('supplier.sales.priceList.from')} required>
          <DatePicker mode='single' value={from} onChange={setFrom} />
        </Field>
        <Field label={t('supplier.sales.priceList.to')}>
          <DatePicker mode='single' value={to} onChange={setTo} disabledDays={from ? { before: from } : undefined} />
        </Field>
      </div>
      <DataTable
        label={t('supplier.sales.priceList.items')}
        columns={columns}
        data={items}
        getRowId={(i) => i.offerId}
        density='compact'
        empty={<p className='px-3 py-3 type-body text-muted-foreground'>{t('supplier.sales.priceList.noItems')}</p>}
      />
      {available.length ? (
        <Select
          value=''
          onValueChange={(offerId) => {
            const offer = offers.find((o) => o.id === offerId);
            if (offer) setItems((prev) => [...prev, { offerId, price: offer.netPrice.replace('.', ',') }]);
          }}
        >
          <SelectTrigger className='w-fit gap-2' aria-label={t('supplier.sales.priceList.add')}>
            <Plus aria-hidden className='size-4' />
            <SelectValue placeholder={t('supplier.sales.priceList.add')} />
          </SelectTrigger>
          <SelectContent>
            {available.map((o) => (
              <SelectItem key={o.id} value={o.id}>
                {o.productName}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      ) : null}
    </FormDialog>
  );
}
