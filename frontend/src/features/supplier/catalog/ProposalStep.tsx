import { Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  isValidGtin,
  normalizeGtin,
  useCatalogSearchQuery,
  type CatalogProduct,
  type NewProductDraft,
} from '@/api/catalog';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { FileUpload } from '@/components/forms/FileUpload';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { Section } from '@/components/layout/Section';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatNumber } from '@/lib/format';


import { CATEGORY_OPTIONS, UNIT_OPTIONS } from './draft';
import { GtinExistsDialog } from './GtinExistsDialog';
import { SimilarProductsSheet } from './SimilarProductsSheet';
import { CatalogWizardPage, useCatalogWizard } from './wizard-context';

type ProposalError = 'GTIN_INVALID' | 'PRODUCT_LOGISTICS_PROFILE_MISSING' | null;

/**
 * SCR-208 Nowy produkt — zgłoszenie. 84: .01 Podobne produkty → DRW-201, .02 Dalej: ceny → SCR-209, .03 Wstecz → SCR-206.
 * X1 409 GTIN_EXISTS → DLG-206, X2 422 GTIN_INVALID, X3 422 PRODUCT_LOGISTICS_PROFILE_MISSING.
 */
export function ProposalStep({ onUseExisting }: { onUseExisting: (product: CatalogProduct) => void }) {
  const { t } = useTranslation();
  const { draft, update, go, saveDraft } = useCatalogWizard();
  const similarSheet = useUrlDialog('DRW-201');
  const gtinDialog = useUrlDialog('DLG-206');
  const [touched, setTouched] = React.useState(false);
  const [error, setError] = React.useState<ProposalError>(null);
  const p = draft.product;

  // Duplicate check while typing (82 SCR-208): GTIN + name against the master catalog.
  const [checkParams, setCheckParams] = React.useState({ gtin: normalizeGtin(p.gtin), name: p.name });
  React.useEffect(() => {
    const id = window.setTimeout(() => setCheckParams({ gtin: normalizeGtin(p.gtin), name: p.name }), 400);
    return () => window.clearTimeout(id);
  }, [p.gtin, p.name]);
  const check = useCatalogSearchQuery(checkParams.gtin || checkParams.name ? checkParams : null);
  const similar = check.data?.similar ?? [];
  const exact = check.data?.exact?.product ?? null;

  const setProduct = (patch: Partial<NewProductDraft['product']>) => {
    setError(null);
    update((d) => ({ ...d, product: { ...d.product, ...patch } }));
  };
  const setAttr = (patch: Partial<NewProductDraft['product']['attributes']>) => setProduct({ attributes: { ...p.attributes, ...patch } });

  const gtin = normalizeGtin(p.gtin);
  const gtinInvalid = Boolean(gtin) && !isValidGtin(gtin);
  const required = (value: string) => (touched && !value.trim() ? t('supplier.sales.proposal.required') : undefined);

  const next = () => {
    setTouched(true);
    if (!p.name.trim() || !p.brand.trim() || !p.category) return;
    if (gtinInvalid) return setError('GTIN_INVALID');
    if (exact) return gtinDialog.openDialog();
    if (!p.grossWeightKg.trim() || !p.dimensionsMm.trim()) return setError('PRODUCT_LOGISTICS_PROFILE_MISSING');
    update((d) => ({ ...d, mode: 'proposal', masterProduct: null, bestSimilarity: similar[0]?.similarity ?? 0 }));
    go('price');
  };

  const top = similar[0];

  return (
    <CatalogWizardPage
      title={t('supplier.sales.proposal.title')}
      subtitle={t('supplier.sales.proposal.subtitle')}
      back={t('supplier.sales.wizard.backToSearch')}
      backTo='find'
      notice={
        <>
          {error ? (
            <Notice tone='danger' layout='banner' title={t(`supplier.sales.errors.${error}.title`)}>
              {t(`supplier.sales.errors.${error}.text`)}
            </Notice>
          ) : null}
          {top ? (
            <Notice
              tone='warning'
              title={t('supplier.sales.proposal.similarTitle', { count: similar.length })}
              action={
                <Button variant='outline' size='sm' onClick={similarSheet.openDialog}>
                  {t('supplier.sales.proposal.similarAction')}
                </Button>
              }
            >
              {t('supplier.sales.proposal.similarText', {
                name: top.product.name,
                score: formatNumber(top.similarity, { minimumFractionDigits: 2, maximumFractionDigits: 2 }),
              })}
            </Notice>
          ) : null}
        </>
      }
      footer={{ onBack: () => go('find'), onSaveDraft: saveDraft, onNext: next, nextLabel: t('supplier.sales.wizard.nextPrice') }}
      summary={
        <>
          <Section title={t('supplier.sales.proposal.logistics')}>
            <div className='flex flex-col gap-4'>
              <Field label={t('supplier.sales.proposal.weight')} required error={required(p.grossWeightKg)}>
                <Input inputMode='decimal' value={p.grossWeightKg} suffix='kg' onChange={(e) => setProduct({ grossWeightKg: e.target.value })} />
              </Field>
              <Field label={t('supplier.sales.proposal.dimensions')} required error={required(p.dimensionsMm)}>
                <Input value={p.dimensionsMm} suffix='mm' onChange={(e) => setProduct({ dimensionsMm: e.target.value })} />
              </Field>
              <Field label={t('supplier.sales.proposal.perPallet')}>
                <NumberStepper value={p.perPallet} onValueChange={(perPallet) => setProduct({ perPallet })} min={1} hint={null} className='w-36' />
              </Field>
              <InfoNote icon={Truck}>{t('supplier.sales.proposal.logisticsNote')}</InfoNote>
            </div>
          </Section>
          <Section title={t('supplier.sales.proposal.photos')}>
            <FileUpload
              accept={['image/jpeg', 'image/png']}
              multiple
              items={p.photos.map((photo) => ({ ...photo, status: 'done' as const }))}
              onFilesSelected={(files) =>
                setProduct({ photos: [...p.photos, ...files.map((f, i) => ({ id: `${Date.now()}-${i}`, name: f.name, size: f.size }))] })
              }
              onRemove={(id) => setProduct({ photos: p.photos.filter((photo) => photo.id !== id) })}
            />
          </Section>
        </>
      }
    >
      <Section title={t('supplier.sales.proposal.data')}>
        <div className='grid gap-x-4 gap-y-5 sm:grid-cols-2'>
          <Field label={t('supplier.sales.proposal.name')} required error={required(p.name)} className='sm:col-span-2'>
            <Input value={p.name} onChange={(e) => setProduct({ name: e.target.value })} />
          </Field>
          <Field label={t('supplier.sales.proposal.brand')} required error={required(p.brand)}>
            <Input value={p.brand} onChange={(e) => setProduct({ brand: e.target.value })} />
          </Field>
          <Field
            label={t('supplier.sales.proposal.gtin')}
            hint={gtin && !gtinInvalid ? t('supplier.sales.find.gtinValid') : undefined}
            error={gtinInvalid ? t('supplier.sales.errors.GTIN_INVALID.field') : undefined}
          >
            <Input inputMode='numeric' value={p.gtin} className='font-mono' onChange={(e) => setProduct({ gtin: e.target.value })} />
          </Field>
          <Field label={t('supplier.sales.proposal.category')} required error={touched && !p.category ? t('supplier.sales.proposal.required') : undefined}>
            <Select value={p.category} onValueChange={(category) => setProduct({ category })}>
              <SelectTrigger className='w-full'>
                <SelectValue placeholder='—' />
              </SelectTrigger>
              <SelectContent>
                {CATEGORY_OPTIONS.map((c) => (
                  <SelectItem key={c} value={c}>
                    {c}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('supplier.sales.proposal.unit')}>
            <Select value={p.unit} onValueChange={(unit) => setProduct({ unit })}>
              <SelectTrigger className='w-full'>
                <SelectValue placeholder='—' />
              </SelectTrigger>
              <SelectContent>
                {UNIT_OPTIONS.map((u) => (
                  <SelectItem key={u} value={u}>
                    {u}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </div>
        <h3 className='mt-6 mb-4 type-heading-3 text-foreground'>{t('supplier.sales.proposal.attributes')}</h3>
        <div className='grid gap-x-4 gap-y-5 sm:grid-cols-2'>
          <Field label={t('supplier.sales.proposal.capacity')}>
            <Input inputMode='decimal' value={p.attributes.capacity} suffix='l' onChange={(e) => setAttr({ capacity: e.target.value })} />
          </Field>
          <Field label={t('supplier.sales.proposal.ph')}>
            <Input inputMode='decimal' value={p.attributes.ph} onChange={(e) => setAttr({ ph: e.target.value })} />
          </Field>
          <Field label={t('supplier.sales.proposal.adr')}>
            <Select value={p.attributes.adrClass} onValueChange={(adrClass) => setAttr({ adrClass })}>
              <SelectTrigger className='w-full'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {(['none', '8', '3'] as const).map((v) => (
                  <SelectItem key={v} value={v}>
                    {t(`supplier.sales.proposal.adrOptions.${v}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          <Field label={t('supplier.sales.proposal.sds')}>
            <Select value={p.attributes.sds} onValueChange={(sds) => setAttr({ sds })}>
              <SelectTrigger className='w-full'>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {(['attached', 'missing'] as const).map((v) => (
                  <SelectItem key={v} value={v}>
                    {t(`supplier.sales.proposal.sdsOptions.${v}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </div>
      </Section>
      <SimilarProductsSheet
        open={similarSheet.open}
        onOpenChange={similarSheet.onOpenChange}
        matches={similar}
        onSame={(product) => {
          similarSheet.closeDialog();
          onUseExisting(product);
        }}
      />
      <GtinExistsDialog
        product={exact}
        open={gtinDialog.open}
        onOpenChange={gtinDialog.onOpenChange}
        onAddOffer={(product) => {
          gtinDialog.closeDialog();
          onUseExisting(product);
        }}
      />
    </CatalogWizardPage>
  );
}
