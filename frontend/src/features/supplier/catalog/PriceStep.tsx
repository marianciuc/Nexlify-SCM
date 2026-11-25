import { EyeOff, Pencil, Percent } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';

import { marginPct, parseDecimalInput } from '@/api/rfq';
import {
  MARGIN_MINIMUM,
  marginBlocksSave,
  MarginMeter,
} from '@/components/domain/orders/MarginMeter';
import {
  TierPriceTableField,
  validateTiers,
  type PriceTier,
} from '@/components/domain/orders/TierPriceTable';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Input } from '@/components/ui/input';
import { formatNumber } from '@/lib/format';


import { CatalogWizardPage, useCatalogWizard } from './wizard-context';

const pct = (value: number) => `${formatNumber(value, { minimumFractionDigits: 1, maximumFractionDigits: 1 })} %`;
const toInput = (value: string) => (value ? formatNumber(value, { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace(/\s/g, '') : '');
/** Company margin policy shown next to the meter (fixture value; the meter blocks below the platform 5 %). */
const POLICY_MIN = 8;

/** SCR-209 Nowy produkt — ceny (84 SCR-209.01 Dalej: stany → SCR-210, .02 Wstecz). X1 422 MARGIN_BELOW_MIN, S1 yellow zone 5–10 %. */
export function PriceStep() {
  const { t } = useTranslation();
  const { draft, update, go, saveDraft } = useCatalogWizard();
  const price = draft.price;
  const [netText, setNetText] = React.useState(toInput(price.netPrice));
  const [costText, setCostText] = React.useState(toInput(price.unitCost));
  const [markupText, setMarkupText] = React.useState(price.markupPct);
  const [touched, setTouched] = React.useState(false);
  const [blocked, setBlocked] = React.useState(false);
  const form = useForm<{ tiers: PriceTier[] }>({ defaultValues: { tiers: price.tiers.map((tier) => ({ ...tier, unitPrice: toInput(tier.unitPrice) })) } });
  const tiers = useWatch({ control: form.control, name: 'tiers' });

  const cost = parseDecimalInput(costText);
  const net =
    price.mode === 'rule'
      ? cost && Number(markupText.replace(',', '.')) >= 0
        ? (Number(cost) * (1 + Number(markupText.replace(',', '.')) / 100)).toFixed(2)
        : null
      : parseDecimalInput(netText);

  const baseMargin = net && cost ? marginPct(net, cost) : null;
  const lastTier = tiers?.[tiers.length - 1];
  const lastTierPrice = lastTier ? parseDecimalInput(String(lastTier.unitPrice)) : null;
  const topMargin = lastTierPrice && cost ? marginPct(lastTierPrice, cost) : baseMargin;
  const lowest = Math.min(baseMargin ?? 100, topMargin ?? 100);

  // Keep the first tier in step with the base price (Figma: tier "od 1 szt." = base price).
  React.useEffect(() => {
    if (net && form.getValues('tiers.0.minQty') === 1) form.setValue('tiers.0.unitPrice', toInput(net));
  }, [net, form]);

  const next = () => {
    setTouched(true);
    if (!net) return;
    if (validateTiers(tiers ?? []).length) return;
    if (baseMargin !== null && marginBlocksSave(lowest)) {
      setBlocked(true);
      return;
    }
    update((d) => ({
      ...d,
      price: {
        ...d.price,
        netPrice: net,
        unitCost: cost ?? '',
        markupPct: markupText,
        tiers: (tiers ?? []).map((tier) => ({ minQty: Number(tier.minQty), unitPrice: parseDecimalInput(String(tier.unitPrice)) ?? '0.00' })),
      },
    }));
    go('stock');
  };

  const productName = draft.mode === 'offer' ? draft.masterProduct?.name : draft.product.name;
  const lowZone = baseMargin !== null && !marginBlocksSave(lowest) && lowest < 10;

  return (
    <CatalogWizardPage
      title={t('supplier.sales.priceStep.title')}
      subtitle={productName ?? ''}
      back={t('supplier.sales.wizard.backToProduct')}
      backTo={draft.mode === 'offer' ? 'offer' : 'proposal'}
      notice={
        blocked && baseMargin !== null && marginBlocksSave(lowest) ? (
          <Notice tone='danger' layout='banner' title={t('supplier.sales.errors.MARGIN_BELOW_MIN.title')}>
            {t('supplier.sales.errors.MARGIN_BELOW_MIN.text', { margin: pct(lowest), minimum: MARGIN_MINIMUM })}
          </Notice>
        ) : lowZone ? (
          <Notice tone='warning' title={t('supplier.sales.priceStep.lowTitle')}>
            {t('supplier.sales.priceStep.lowText', { margin: pct(lowest) })}
          </Notice>
        ) : null
      }
      footer={{
        onBack: () => go(draft.mode === 'offer' ? 'offer' : 'proposal'),
        onSaveDraft: saveDraft,
        onNext: next,
        nextLabel: t('supplier.sales.wizard.nextStock'),
      }}
      summary={
        <>
          <Section title={t('supplier.sales.priceStep.margin')}>
            <div className='flex flex-col gap-4'>
              <MarginMeter percent={baseMargin ?? 0} className='max-w-none' />
              <KeyValueList density='flush'
                items={[
                  { label: t('supplier.sales.priceStep.marginBase'), value: baseMargin === null ? '—' : pct(baseMargin) },
                  { label: t('supplier.sales.priceStep.marginTop'), value: topMargin === null ? '—' : pct(topMargin) },
                  { label: t('supplier.sales.priceStep.policy'), value: pct(POLICY_MIN) },
                ]}
              />
            </div>
          </Section>
          <InfoNote icon={EyeOff}>{t('supplier.sales.priceStep.privateNote')}</InfoNote>
        </>
      }
    >
      <Section title={t('supplier.sales.priceStep.base')}>
        <div className='flex flex-col gap-5'>
          <Field label={t('supplier.sales.priceStep.method')}>
            <RadioCardGroup
              value={price.mode}
              onValueChange={(mode) => update((d) => ({ ...d, price: { ...d.price, mode: mode as 'manual' | 'rule' } }))}
              className='grid-cols-1 sm:grid-cols-2'
            >
              <RadioCard value='manual' icon={Pencil} title={t('supplier.sales.priceStep.manual')} description={t('supplier.sales.priceStep.manualText')} />
              <RadioCard value='rule' icon={Percent} title={t('supplier.sales.priceStep.rule')} description={t('supplier.sales.priceStep.ruleText')} />
            </RadioCardGroup>
          </Field>
          <div className='grid gap-4 sm:grid-cols-2'>
            {price.mode === 'manual' ? (
              <Field label={t('supplier.sales.priceStep.net')} required error={touched && !net ? t('supplier.sales.priceStep.netRequired') : undefined}>
                <Input inputMode='decimal' value={netText} suffix={t('supplier.sales.priceStep.perUnit')} onChange={(e) => (setNetText(e.target.value), setBlocked(false))} />
              </Field>
            ) : (
              <Field label={t('supplier.sales.priceStep.markup')} required error={touched && !net ? t('supplier.sales.priceStep.netRequired') : undefined}>
                <Input inputMode='decimal' value={markupText} suffix='%' onChange={(e) => (setMarkupText(e.target.value), setBlocked(false))} />
              </Field>
            )}
            <Field label={t('supplier.sales.priceStep.cost')}>
              <Input inputMode='decimal' value={costText} suffix={t('supplier.sales.priceStep.perUnit')} onChange={(e) => (setCostText(e.target.value), setBlocked(false))} />
            </Field>
          </div>
        </div>
      </Section>
      <Section title={t('supplier.sales.priceStep.tiers')}>
        <TierPriceTableField control={form.control} name='tiers' />
      </Section>
    </CatalogWizardPage>
  );
}
