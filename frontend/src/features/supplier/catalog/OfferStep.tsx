import { useRouter } from '@tanstack/react-router';
import { CircleCheck, Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerOffersQuery, useSellerWarehousesQuery, type BatchPolicy } from '@/api/catalog';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';


import { CatalogWizardPage, useCatalogWizard } from './wizard-context';

const POLICIES: BatchPolicy[] = ['FEFO', 'FIFO', 'LIFO'];

/** SCR-207 Nowy produkt — oferta do istniejącego (84 SCR-207.01 Dalej: ceny → SCR-209, .02 Wstecz → SCR-206). X1: 409 OFFER_EXISTS. */
export function OfferStep() {
  const { t } = useTranslation();
  const router = useRouter();
  const { draft, update, go, saveDraft } = useCatalogWizard();
  const offers = useSellerOffersQuery();
  const warehouses = useSellerWarehousesQuery();
  const [touched, setTouched] = React.useState(false);
  const product = draft.masterProduct;

  React.useEffect(() => {
    if (!draft.offer.warehouseId && warehouses.data?.[0]) {
      update((d) => ({ ...d, offer: { ...d.offer, warehouseId: warehouses.data![0]!.id } }));
    }
  }, [draft.offer.warehouseId, warehouses.data, update]);

  const existing = product ? offers.data?.find((o) => o.masterProductId === product.id && o.status !== 'ARCHIVED') : undefined;
  const [showExists, setShowExists] = React.useState(false);
  const skuError = touched && !draft.offer.sku.trim() ? t('supplier.sales.offerStep.skuRequired') : undefined;

  const next = () => {
    setTouched(true);
    if (existing) {
      setShowExists(true);
      return;
    }
    if (!product || !draft.offer.sku.trim()) return;
    go('price');
  };

  const setOffer = (patch: Partial<typeof draft.offer>) => update((d) => ({ ...d, offer: { ...d.offer, ...patch } }));

  return (
    <CatalogWizardPage
      title={t('supplier.sales.offerStep.title')}
      subtitle={t('supplier.sales.offerStep.subtitle')}
      back={t('supplier.sales.wizard.backToSearch')}
      backTo='find'
      notice={
        showExists && existing ? (
          <Notice
            tone='danger'
            layout='banner'
            title={t('supplier.sales.errors.OFFER_EXISTS.title')}
            action={
              <Button variant='outline' size='sm' onClick={() => void router.navigate({ href: `/supplier/offers/${encodeURIComponent(existing.id)}` })}>
                {t('supplier.sales.errors.OFFER_EXISTS.action')}
              </Button>
            }
          >
            {t('supplier.sales.errors.OFFER_EXISTS.text')}
          </Notice>
        ) : !product ? (
          <Notice tone='warning' title={t('supplier.sales.offerStep.noProduct')} />
        ) : null
      }
      footer={{
        onBack: () => go('find'),
        onSaveDraft: saveDraft,
        onNext: next,
        nextLabel: t('supplier.sales.wizard.nextPrice'),
        nextDisabled: !product,
      }}
      summary={
        product ? (
          <Section title={t('supplier.sales.offerStep.catalog')}>
            <div className='flex flex-col gap-4'>
              <KeyValueList density='flush'
                items={[
                  { label: t('supplier.sales.offerStep.name'), value: product.name },
                  { label: t('supplier.sales.offerStep.gtin'), value: <span className='font-mono'>{product.gtin}</span> },
                  { label: t('supplier.sales.offerStep.category'), value: product.category },
                  { label: t('supplier.sales.offerStep.unit'), value: product.unit },
                  { label: t('supplier.sales.offerStep.pallet'), value: product.pallet },
                ]}
              />
              <InfoNote icon={Lock}>{t('supplier.sales.offerStep.sharedNote')}</InfoNote>
              <div className='flex items-center gap-1.5 type-caption text-muted-foreground'>
                {product.verified ? <StatusChip tone='success' icon={CircleCheck} label={t('supplier.sales.offerStep.verified')} /> : null}
                {t('supplier.sales.offerStep.sellers', { count: product.sellers })}
              </div>
            </div>
          </Section>
        ) : undefined
      }
    >
      <Section title={t('supplier.sales.offerStep.yourOffer')}>
        <div className='grid gap-x-4 gap-y-5 sm:grid-cols-2'>
          <Field label={t('supplier.sales.offerStep.sku')} required error={skuError}>
            <Input value={draft.offer.sku} onChange={(event) => setOffer({ sku: event.target.value })} />
          </Field>
          <Field label={t('supplier.sales.offerStep.batchPolicy')} hint={t('supplier.sales.offerStep.batchHint')}>
            <Select value={draft.offer.batchPolicy} onValueChange={(value) => setOffer({ batchPolicy: value as BatchPolicy })}>
              <SelectTrigger className='w-full'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {POLICIES.map((p) => (
                  <SelectItem key={p} value={p}>
                    {t(`supplier.sales.offerStep.policy.${p}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('supplier.sales.offerStep.moq')}>
            <NumberStepper value={draft.offer.moq} onValueChange={(moq) => setOffer({ moq })} min={1} hint={null} className='w-36' />
          </Field>
          <Field label={t('supplier.sales.offerStep.multiple')}>
            <NumberStepper value={draft.offer.multiple} onValueChange={(multiple) => setOffer({ multiple })} min={1} hint={null} className='w-36' />
          </Field>
          <Field label={t('supplier.sales.offerStep.warehouses')}>
            <Select value={draft.offer.warehouseId} onValueChange={(warehouseId) => setOffer({ warehouseId })}>
              <SelectTrigger className='w-full'>
                <SelectValue />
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
        </div>
      </Section>
    </CatalogWizardPage>
  );
}
