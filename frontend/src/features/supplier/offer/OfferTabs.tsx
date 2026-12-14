import { Save } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSavePackagingMutation } from '@/api/catalog/seller-pricing-queries';
import type { OfferDetail, OfferWarehouseStock, PriceHistoryEntry } from '@/api/catalog/seller-pricing-types';
import { isApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatDateTime, formatMoney, formatQuantity } from '@/lib/format';

import type { OfferBanner } from './OfferDetailScreen';

/** SCR-203 Dostępność: stock per warehouse, MOQ, multiple, lead time, batch policy. */
export function OfferAvailabilityTab({ detail }: { detail: OfferDetail }) {
  const { t } = useTranslation();
  const { offer } = detail;
  const columns = React.useMemo<DataTableColumn<OfferWarehouseStock>[]>(
    () => [
      { id: 'wh', header: t('supplier.sales.offer.availability.warehouse'), meta: { label: t('supplier.sales.offer.availability.warehouse'), mobile: 'title' }, cell: ({ row }) => `${row.original.code} · ${row.original.name}` },
      { id: 'available', header: t('supplier.sales.offer.availability.available'), meta: { label: t('supplier.sales.offer.availability.available'), type: 'number', width: '140px' }, cell: ({ row }) => formatQuantity(row.original.available, offer.unit) },
      { id: 'reserved', header: t('supplier.sales.offer.availability.reserved'), meta: { label: t('supplier.sales.offer.availability.reserved'), type: 'number', width: '140px' }, cell: ({ row }) => formatQuantity(row.original.reserved, offer.unit) },
    ],
    [t, offer.unit],
  );
  return (
    <>
      <Section title={t('supplier.sales.offer.availability.title')} contentClassName='pt-3'>
        <DataTable label={t('supplier.sales.offer.availability.title')} columns={columns} data={detail.stock} getRowId={(s) => s.code} density='compact' />
      </Section>
      <Section title={t('supplier.sales.offer.availability.terms')}>
        <KeyValueList
          items={[
            { id: 'moq', label: t('supplier.sales.offer.availability.moq'), value: formatQuantity(offer.moq, offer.unit) },
            { id: 'multiple', label: t('supplier.sales.offer.availability.multiple'), value: formatQuantity(offer.multiple, offer.unit) },
            { id: 'lead', label: t('supplier.sales.offer.availability.lead'), value: t('supplier.sales.common.days', { count: detail.leadTimeDays }) },
            { id: 'policy', label: t('supplier.sales.offer.availability.policy'), value: offer.batchPolicy },
          ]}
        />
      </Section>
    </>
  );
}

/** SCR-203 Opakowanie: packaging profile (drives the delivery quote); 422 PACKAGING_INVALID (X2). */
export function OfferPackagingTab({ detail, onBanner }: { detail: OfferDetail; onBanner: (banner: OfferBanner) => void }) {
  const { t } = useTranslation();
  const save = useSavePackagingMutation();
  const { offer, packaging } = detail;
  const [moq, setMoq] = React.useState(offer.moq);
  const [multiple, setMultiple] = React.useState(offer.multiple);
  const [perCarton, setPerCarton] = React.useState(packaging.unitsPerCarton);
  const [cartons, setCartons] = React.useState(packaging.cartonsPerPallet);
  const [weight, setWeight] = React.useState(packaging.grossWeightKg.replace('.', ','));
  const [dims, setDims] = React.useState(packaging.dimensionsMm);
  // Vault 33 §3: the packaging is the master product's; locked for sellers once the catalogue has it.
  const editable = detail.packagingEditable !== false;

  const onSave = async () => {
    onBanner(null);
    const next = { unitsPerCarton: perCarton, cartonsPerPallet: cartons, grossWeightKg: weight.replace(',', '.'), dimensionsMm: dims };
    const packagingChanged =
      next.unitsPerCarton !== packaging.unitsPerCarton ||
      next.cartonsPerPallet !== packaging.cartonsPerPallet ||
      Number(next.grossWeightKg) !== Number(packaging.grossWeightKg) ||
      next.dimensionsMm.trim() !== packaging.dimensionsMm.trim();
    try {
      await save.mutateAsync({
        offerId: offer.id,
        moq,
        multiple,
        packaging: next,
        masterProductId: offer.masterProductId,
        packagingChanged,
      });
      toast.success(t('supplier.sales.offer.packaging.saved'));
    } catch (e) {
      if (isApiError(e) && e.code === 'PACKAGING_INVALID') onBanner({ code: 'PACKAGING_INVALID' });
      else if (isApiError(e) && e.code === 'PACKAGING_MASTER_LOCKED') toast.error(t('supplier.sales.offer.packaging.locked'));
      else if (!isPlanRestriction(e)) toast.error(t('supplier.sales.apiErrors.generic.title'));
    }
  };

  return (
    <Section
      title={t('supplier.sales.offer.packaging.title')}
      description={t('supplier.sales.offer.packaging.description')}
      footer={
        <Button onClick={onSave} loading={save.isPending}>
          <Save aria-hidden />
          {t('supplier.sales.offer.packaging.save')}
        </Button>
      }
    >
      <p className='type-caption mb-4 text-muted-foreground'>{t('supplier.sales.offer.packaging.masterNote')}</p>
      <div className='grid gap-4 sm:grid-cols-2'>
        <Field label={t('supplier.sales.offer.availability.moq')}>
          <NumberStepper value={moq} onValueChange={setMoq} min={0} unit={offer.unit} hint={offer.unit} />
        </Field>
        <Field label={t('supplier.sales.offer.availability.multiple')}>
          <NumberStepper value={multiple} onValueChange={setMultiple} min={0} unit={offer.unit} hint={offer.unit} />
        </Field>
        <Field label={t('supplier.sales.offer.packaging.perCarton')}>
          <NumberStepper value={perCarton} onValueChange={setPerCarton} min={0} unit={offer.unit} hint={offer.unit} disabled={!editable} />
        </Field>
        <Field label={t('supplier.sales.offer.packaging.perPallet')}>
          <NumberStepper value={cartons} onValueChange={setCartons} min={0} hint={t('supplier.sales.offer.packaging.cartons')} disabled={!editable} />
        </Field>
        <Field label={t('supplier.sales.offer.packaging.weight')}>
          <Input value={weight} onChange={(e) => setWeight(e.target.value)} inputMode='decimal' suffix='kg' disabled={!editable} />
        </Field>
        <Field label={t('supplier.sales.offer.packaging.dimensions')}>
          <Input value={dims} onChange={(e) => setDims(e.target.value)} suffix='mm' disabled={!editable} />
        </Field>
      </div>
    </Section>
  );
}

/** SCR-203 Historia cen. */
export function OfferHistoryTab({ detail }: { detail: OfferDetail }) {
  const { t } = useTranslation();
  const columns = React.useMemo<DataTableColumn<PriceHistoryEntry>[]>(
    () => [
      { id: 'at', header: t('supplier.sales.offer.history.at'), meta: { label: t('supplier.sales.offer.history.at'), width: '170px', mobile: 'subtitle' }, cell: ({ row }) => formatDateTime(row.original.at) },
      { id: 'event', header: t('supplier.sales.offer.history.event'), meta: { label: t('supplier.sales.offer.history.event'), mobile: 'title' }, cell: ({ row }) => t(`supplier.sales.offer.history.events.${row.original.event}`) },
      { id: 'source', header: t('supplier.sales.offer.history.source'), meta: { label: t('supplier.sales.offer.history.source'), width: '150px' }, cell: ({ row }) => t(`supplier.sales.offers.source.${row.original.source}`) },
      { id: 'by', header: t('supplier.sales.offer.history.by'), meta: { label: t('supplier.sales.offer.history.by'), width: '170px' }, cell: ({ row }) => row.original.by },
      { id: 'price', header: t('supplier.sales.offer.history.price'), meta: { label: t('supplier.sales.offer.history.price'), type: 'number', width: '120px', mobile: 'trailing' }, cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.netPrice)}</span> },
    ],
    [t],
  );
  return (
    <Section title={t('supplier.sales.offer.history.title')} contentClassName='pt-3'>
      <DataTable label={t('supplier.sales.offer.history.title')} columns={columns} data={detail.history} getRowId={(h, i) => `${h.at}-${i}`} />
    </Section>
  );
}
