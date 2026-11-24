import { useRouter } from '@tanstack/react-router';
import { FileText } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerWarehousesQuery } from '@/api/catalog';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { InfoNote, Notice } from '../common';

import { CatalogWizardPage, useCatalogWizard } from './wizard-context';

const isoDate = (date: Date | undefined) =>
  date ? `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}` : '';

/** SCR-210 Nowy produkt — stany (84 .01 Dalej: podsumowanie, .02 Przyjmę towar później, .03 Wstecz). X1 422 WAREHOUSE_REQUIRED → SCR-805. */
export function StockStep() {
  const { t } = useTranslation();
  const { draft, update, go, saveDraft } = useCatalogWizard();
  const router = useRouter();
  const warehouses = useSellerWarehousesQuery();
  const [error, setError] = React.useState(false);
  const stock = draft.stock;
  const warehouse = warehouses.data?.find((w) => w.id === stock.warehouseId);
  const setStock = (patch: Partial<typeof stock>) => {
    setError(false);
    update((d) => ({ ...d, stock: { ...d.stock, ...patch } }));
  };

  const next = () => {
    if (!warehouse) {
      setError(true);
      return;
    }
    setStock({ later: false });
    go('review');
  };

  const productName = draft.mode === 'offer' ? draft.masterProduct?.name : draft.product.name;

  return (
    <CatalogWizardPage
      title={t('supplier.sales.stockStep.title')}
      subtitle={productName ?? ''}
      back={t('supplier.sales.wizard.backToPrice')}
      backTo='price'
      notice={
        error ? (
          <Notice
            tone='danger'
            layout='banner'
            title={t('supplier.sales.errors.WAREHOUSE_REQUIRED.title')}
            action={
              // SCR-805 belongs to the company batch; navigate by href so this file does not need its route.
              <Button variant='outline' size='sm' onClick={() => void router.navigate({ href: '/company/locations' })}>
                {t('supplier.sales.errors.WAREHOUSE_REQUIRED.action')}
              </Button>
            }
          >
            {t('supplier.sales.errors.WAREHOUSE_REQUIRED.text')}
          </Notice>
        ) : null
      }
      footer={{
        onBack: () => go('price'),
        onSaveDraft: saveDraft,
        onNext: next,
        nextLabel: t('supplier.sales.wizard.nextReview'),
        start: (
          <Button
            variant='ghost'
            onClick={() => {
              setStock({ later: true });
              go('review');
            }}
          >
            {t('supplier.sales.wizard.stockLater')}
          </Button>
        ),
      }}
    >
      <Section
        title={t('supplier.sales.stockStep.initial')}
        description={t('supplier.sales.stockStep.policy', { policy: draft.offer.batchPolicy })}
      >
        <div className='flex flex-col gap-4'>
          <div className='grid gap-4 sm:grid-cols-2 lg:grid-cols-[minmax(0,1.6fr)_repeat(4,minmax(0,1fr))]'>
            <Field label={t('supplier.sales.stockStep.warehouse')} error={error ? t('supplier.sales.stockStep.chooseWarehouse') : undefined}>
              <Select value={stock.warehouseId} onValueChange={(warehouseId) => setStock({ warehouseId })}>
                <SelectTrigger className='w-full'>
                  <SelectValue placeholder={t('supplier.sales.stockStep.chooseWarehouse')} />
                </SelectTrigger>
                <SelectContent>
                  {(warehouses.data ?? []).map((w) => (
                    <SelectItem key={w.id} value={w.id}>
                      {w.code} · {w.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </Field>
            <Field label={t('supplier.sales.stockStep.quantity')}>
              <Input
                inputMode='numeric'
                value={String(stock.quantity)}
                suffix='szt.'
                className='font-semibold tabular-nums'
                onChange={(e) => setStock({ quantity: Number(e.target.value.replace(/\D/g, '')) || 0 })}
              />
            </Field>
            <Field label={t('supplier.sales.stockStep.batch')}>
              <Input value={stock.batch} className='font-mono' onChange={(e) => setStock({ batch: e.target.value })} />
            </Field>
            <Field label={t('supplier.sales.stockStep.expiry')}>
              <DatePicker
                mode='single'
                value={stock.expiry ? new Date(`${stock.expiry}T12:00:00`) : undefined}
                onChange={(date) => setStock({ expiry: isoDate(date) })}
              />
            </Field>
            <Field label={t('supplier.sales.stockStep.location')}>
              <Input value={stock.location} className='font-mono' onChange={(e) => setStock({ location: e.target.value })} />
            </Field>
          </div>
          <InfoNote icon={FileText}>
            {warehouse
              ? t('supplier.sales.stockStep.receiptNote', { number: `PZ/${warehouse.code}/2026/11/0043` })
              : t('supplier.sales.stockStep.laterNote')}
          </InfoNote>
        </div>
      </Section>
    </CatalogWizardPage>
  );
}
