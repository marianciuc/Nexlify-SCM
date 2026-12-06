import { Link, useNavigate } from '@tanstack/react-router';
import { Eye, FileText, Lock, Pause, Pencil, Play, Save, ShieldCheck, Tag } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { marginPct, MIN_MARGIN_PCT, WARN_MARGIN_PCT } from '@/api/catalog/seller-pricing-math';
import {
  marginViolations,
  useOfferDetailQuery,
  useSaveOfferPriceMutation,
} from '@/api/catalog/seller-pricing-queries';
import type { OfferDetail, PriceMode } from '@/api/catalog/seller-pricing-types';
import { useChangeOfferStatusMutation } from '@/api/catalog/seller-queries';
import { isApiError } from '@/api/http';
import { IconList, IconListItem } from '@/components/data/IconList';
import { MarginMeter } from '@/components/domain/orders/MarginMeter';
import { TierPriceTable } from '@/components/domain/orders/TierPriceTable';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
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
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useCan } from '@/lib/access';
import { formatMoney } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { pct, useCanSeeMoney } from '../common/sales';
import { PauseOfferDialog } from '../offers/PauseOfferDialog';

import { MarginOverrideDialog } from './MarginOverrideDialog';
import { OfferAvailabilityTab, OfferHistoryTab, OfferPackagingTab } from './OfferTabs';
import { TierEditDialog } from './TierEditDialog';

type Tab = 'price' | 'availability' | 'packaging' | 'history';
export type OfferBanner = { code: 'MARGIN_BELOW_MIN'; margin: number } | { code: 'PACKAGING_INVALID' } | null;

const toInput = (price: string) => price.replace('.', ',');
const parsePrice = (value: string) => {
  const n = Number(value.replace(/\s|zł/g, '').replace(',', '.'));
  return Number.isFinite(n) && n > 0 ? n.toFixed(2) : null;
};

/** SCR-203 Oferta — szczegóły. 84: .01 → DLG-201, .02 Zapisz cenę, .03 → DLG-202, .04 → DLG-203, .05 tabs, .06 → SCR-103. */
export function OfferDetailScreen({ offerId }: { offerId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useOfferDetailQuery(offerId);
  const detail = query.data;
  useCrumbLabel(detail?.offer.productName);
  const back = <BackLink to='/supplier/offers'>{t('supplier.sales.offer.back')}</BackLink>;

  if (!detail) {
    const notFound = isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('supplier.sales.offer.loadingTitle') }}
        state={
          query.isError
            ? {
                type: notFound ? 'notFound' : 'error',
                title: notFound ? t('supplier.sales.offer.notFound') : undefined,
                onRetry: notFound ? undefined : () => void query.refetch(),
                onBack: () => void navigate({ to: '/supplier/offers' }),
              }
            : { type: 'loading' }
        }
      >
        {null}
      </DetailPage>
    );
  }
  return <OfferDetailContent key={detail.offer.id + detail.offer.netPrice + detail.mode} detail={detail} back={back} />;
}

function OfferDetailContent({ detail, back }: { detail: OfferDetail; back: React.ReactNode }) {
  const { t } = useTranslation();
  const money = useCanSeeMoney();
  const canOverride = useCan('price.belowMargin');
  const { offer } = detail;
  const [tab, setTab] = React.useState<Tab>('price');
  const [priceInput, setPriceInput] = React.useState(toInput(offer.netPrice));
  const [mode, setMode] = React.useState<PriceMode>(detail.mode);
  const [banner, setBanner] = React.useState<OfferBanner>(null);
  const save = useSaveOfferPriceMutation();
  const resume = useChangeOfferStatusMutation();
  const tiers = useUrlDialog('DLG-201');
  const override = useUrlDialog('DLG-202');
  const pause = useUrlDialog('DLG-203');

  const rulePrice = React.useMemo(() => {
    const r = detail.rule;
    if (!r) return null;
    const raw = Number(offer.unitCost) * (1 + r.markupPct / 100);
    const step = Number(r.rounding);
    return (Math.round(raw / step) * step).toFixed(2);
  }, [detail.rule, offer.unitCost]);
  const draftPrice = mode === 'rule' && rulePrice ? rulePrice : parsePrice(priceInput);
  const draftMargin = draftPrice ? marginPct(draftPrice, offer.unitCost) : null;
  const channelMargin = detail.lowestChannel ? marginPct(detail.lowestChannel.netPrice, offer.unitCost) : null;
  const overrideActive = detail.override && detail.override.validUntil.slice(0, 10) >= new Date().toISOString().slice(0, 10) ? detail.override : null;
  const warehouses = detail.stock.map((s) => s.code).join(', ');

  const onSave = async () => {
    if (!draftPrice) return;
    setBanner(null);
    try {
      await save.mutateAsync({ offerId: offer.id, mode, netPrice: draftPrice });
      toast.success(t('supplier.sales.offer.saved'));
    } catch (e) {
      const v = marginViolations(e)[0];
      if (v) setBanner({ code: 'MARGIN_BELOW_MIN', margin: v.marginPct });
      else if (!isPlanRestriction(e)) toast.error(t('supplier.sales.apiErrors.generic.title'));
    }
  };

  const bannerNode =
    banner?.code === 'MARGIN_BELOW_MIN' ? (
      <Notice
        tone='danger'
        layout='banner'
        title={t('supplier.sales.offer.banner.belowMin.title', { margin: pct(banner.margin), min: MIN_MARGIN_PCT })}
        action={
          canOverride ? (
            <Button size='sm' variant='outline' onClick={override.openDialog}>
              {t('supplier.sales.offer.override')}
            </Button>
          ) : undefined
        }
      >
        422 MARGIN_BELOW_MIN
      </Notice>
    ) : banner?.code === 'PACKAGING_INVALID' ? (
      <Notice tone='danger' layout='banner' title={t('supplier.sales.apiErrors.PACKAGING_INVALID.title')}>
        {t('supplier.sales.offer.banner.packaging')}
      </Notice>
    ) : money && draftMargin !== null && draftMargin >= MIN_MARGIN_PCT && draftMargin < WARN_MARGIN_PCT ? (
      <Notice tone='warning' layout='banner' title={t('supplier.sales.offer.banner.low.title', { margin: pct(draftMargin) })}>
        {t('supplier.sales.offer.banner.low.text', { min: MIN_MARGIN_PCT })}
      </Notice>
    ) : null;

  return (
    <DetailPage
      header={{
        eyebrow: back,
        title: offer.productName,
        status:
          offer.masterStatus === 'PROVISIONAL' ? (
            <StatusChip size='md' machine='masterProduct' status='PROVISIONAL' />
          ) : (
            <StatusChip size='md' machine='offer' status={offer.status} />
          ),
        meta: t('supplier.sales.offer.meta', { gtin: offer.gtin, warehouses, status: t(`supplier.sales.offer.statusText.${offer.status}`) }),
        actions: (
          <>
            {offer.status === 'PAUSED' ? (
              <Button
                variant='ghost'
                loading={resume.isPending}
                onClick={() => resume.mutate({ offerId: offer.id, action: 'resume' }, { onSuccess: () => toast.success(t('supplier.sales.offers.resumed')) })}
              >
                <Play aria-hidden />
                {t('supplier.sales.offer.resume')}
              </Button>
            ) : offer.status !== 'ARCHIVED' ? (
              <Button variant='ghost' onClick={pause.openDialog}>
                <Pause aria-hidden />
                {t('supplier.sales.offer.pause')}
              </Button>
            ) : null}
            {tab === 'price' ? (
              <Button onClick={onSave} loading={save.isPending} disabled={!draftPrice}>
                <Save aria-hidden />
                {t('supplier.sales.offer.savePrice')}
              </Button>
            ) : null}
          </>
        ),
      }}
      above={bannerNode}
      tabs={
        <Tabs value={tab} onValueChange={(v) => setTab(v as Tab)}>
          <TabsList variant='line' aria-label={t('supplier.sales.offer.tabs.label')}>
            {(['price', 'availability', 'packaging', 'history'] as const).map((key) => (
              <TabsTrigger key={key} value={key}>
                {t(`supplier.sales.offer.tabs.${key}`)}
              </TabsTrigger>
            ))}
          </TabsList>
        </Tabs>
      }
      aside={
        tab === 'price' ? (
          money ? (
            <>
              <Section title={t('supplier.sales.offer.margin.title')}>
                <div className='flex flex-col gap-3'>
                  <MarginMeter
                    className='max-w-none'
                    percent={channelMargin ?? draftMargin ?? 0}
                    override={overrideActive ? { approvedBy: overrideActive.approvedBy, approvedAt: overrideActive.approvedAt } : null}
                    label={detail.lowestChannel ? t(`supplier.sales.offer.margin.on.${detail.lowestChannel.kind}`) : t('supplier.sales.offer.margin.base')}
                  />
                  <KeyValueList
                    items={[
                      { id: 'cost', label: t('supplier.sales.offer.margin.cost'), value: formatMoney(offer.unitCost) },
                      { id: 'base', label: t('supplier.sales.offer.margin.base'), value: draftMargin !== null ? pct(draftMargin) : '—' },
                      { id: 'min', label: t('supplier.sales.offer.margin.minimum'), value: pct(MIN_MARGIN_PCT) },
                    ]}
                  />
                  {canOverride ? (
                    <Button variant='ghost' className='self-start' onClick={override.openDialog}>
                      <ShieldCheck aria-hidden />
                      {t('supplier.sales.offer.override')}
                    </Button>
                  ) : (
                    <InfoNote icon={Lock}>{t('supplier.sales.offer.overrideLocked')}</InfoNote>
                  )}
                </div>
              </Section>
              <InfoNote icon={Eye}>{t('supplier.sales.offer.margin.privacy')}</InfoNote>
            </>
          ) : (
            <InfoNote icon={Lock}>{t('supplier.sales.offer.margin.hidden')}</InfoNote>
          )
        ) : undefined
      }
      asideLabel={t('supplier.sales.offer.margin.title')}
    >
      <div role='tabpanel' aria-label={t(`supplier.sales.offer.tabs.${tab}`)} className='flex flex-col gap-6'>
        {tab === 'price' ? (
          <>
            <Section title={t('supplier.sales.offer.price.title')}>
              <div className='flex flex-col gap-4'>
                <div className='grid gap-4 sm:grid-cols-[minmax(0,1fr)_240px]'>
                  <Field
                    label={t('supplier.sales.offer.price.base')}
                    hint={mode === 'rule' && detail.rule ? t('supplier.sales.offer.price.ruleHint', { markup: detail.rule.markupPct, cost: formatMoney(offer.unitCost) }) : undefined}
                    error={mode === 'manual' && !draftPrice ? t('supplier.sales.offer.price.invalid') : undefined}
                  >
                    <Input
                      value={mode === 'rule' && rulePrice ? toInput(rulePrice) : priceInput}
                      onChange={(e) => (setPriceInput(e.target.value), setBanner(null))}
                      inputMode='decimal'
                      suffix='zł'
                      disabled={mode === 'rule'}
                    />
                  </Field>
                  <Field id='scr203-mode' label={t('supplier.sales.offer.price.mode')}>
                    <Select value={mode} onValueChange={(v) => (setMode(v as PriceMode), setBanner(null))}>
                      <SelectTrigger id='scr203-mode' className='w-full'>
                        <SelectValue />
                      </SelectTrigger>
                      <SelectContent>
                        <SelectItem value='manual'>{t('supplier.sales.offer.price.modes.manual')}</SelectItem>
                        <SelectItem value='rule' disabled={!detail.rule}>
                          {t('supplier.sales.offer.price.modes.rule')}
                        </SelectItem>
                      </SelectContent>
                    </Select>
                  </Field>
                </div>
                <TierPriceTable tiers={offer.tiers} unit={offer.unit} />
                <Button variant='outline' className='self-start' onClick={tiers.openDialog}>
                  <Pencil aria-hidden />
                  {t('supplier.sales.offer.editTiers')}
                </Button>
              </div>
            </Section>
            <Section title={t('supplier.sales.offer.channels.title')} contentClassName='py-1'>
              {detail.channels.length ? (
                <IconList label={t('supplier.sales.offer.channels.title')}>
                  {detail.channels.map((c) => (
                    <IconListItem truncate
                      key={`${c.kind}-${c.id}`}
                      icon={c.kind === 'priceList' ? Tag : FileText}
                      href={c.kind === 'contract' ? `/supplier/pricing/contracts/${encodeURIComponent(c.id)}` : '/supplier/pricing'}
                      title={t(`supplier.sales.offer.channels.${c.kind}Name`, { name: c.name })}
                      caption={
                        c.kind === 'priceList'
                          ? t('supplier.sales.offer.channels.priceListCaption', {
                              price: formatMoney(c.netPrice),
                              buyers: c.buyersCount ? t('supplier.sales.offer.channels.buyers', { count: c.buyersCount }) : t('supplier.sales.offer.channels.allBuyers'),
                            })
                          : t('supplier.sales.offer.channels.contractCaption', { price: formatMoney(c.netPrice), qty: c.minQty ?? 1, unit: offer.unit, to: c.validTo ? c.validTo.split('-').reverse().join('.') : '—' })
                      }
                      trailing={
                        c.kind === 'priceList' ? (
                          <StatusChip tone='info' icon={Tag} label={t('supplier.sales.offer.channels.priceList')} />
                        ) : (
                          <StatusChip tone='success' icon={FileText} label={t('supplier.sales.offer.channels.contract')} />
                        )
                      }
                    />
                  ))}
                </IconList>
              ) : (
                <p className='py-3 type-body text-muted-foreground'>
                  {t('supplier.sales.offer.channels.empty')}{' '}
                  <Link to='/supplier/pricing' className='text-primary hover:underline'>
                    {t('supplier.sales.offer.channels.goToPricing')}
                  </Link>
                </p>
              )}
            </Section>
          </>
        ) : null}
        {tab === 'availability' ? <OfferAvailabilityTab detail={detail} /> : null}
        {tab === 'packaging' ? <OfferPackagingTab detail={detail} onBanner={setBanner} /> : null}
        {tab === 'history' ? <OfferHistoryTab detail={detail} /> : null}
      </div>

      <TierEditDialog open={tiers.open} onOpenChange={tiers.onOpenChange} offer={offer} />
      <MarginOverrideDialog
        open={override.open}
        onOpenChange={override.onOpenChange}
        offer={offer}
        netPrice={draftPrice ?? offer.netPrice}
        onSaved={() => setBanner(null)}
      />
      <PauseOfferDialog offer={offer} open={pause.open} onOpenChange={pause.onOpenChange} />
    </DetailPage>
  );
}
