import { Link } from '@tanstack/react-router';
import { ArrowLeft } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useForecastSettings, useHasForecast, useReplenishmentDetail } from '@/api/analytics/forecast';
import { useSubscription } from '@/api/company';
import { isApiError } from '@/api/http';
import { useProductQuery } from '@/api/warehouse/products';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { PageHeader } from '@/components/layout/PageHeader';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { buttonVariants } from '@/components/ui/button-variants';
import { cn } from '@/lib/utils';

import { analysisErrorCopy } from '../analysis-errors';
import { ProLock } from '../ProLock';
import { ReplenishmentStatusChip } from '../replenishment/StatusTiles';

import { ForecastBlock } from './ForecastBlock';
import { LeadTimeBlock } from './LeadTimeBlock';
import { PurchasePricesBlock } from './PurchasePricesBlock';
import { ReorderPointBlock } from './ReorderPointBlock';
import { RunsBlock } from './RunsBlock';
import { SalesBlock } from './SalesBlock';
import { SeasonalityBlock } from './SeasonalityBlock';

/**
 * SCR-A02 "Produkt: prognoza i obliczenia". The free blocks (sales, purchase prices) work on every plan; the Pro ones
 * (forecast, seasonality, reorder point, lead time, runs) are one lock card without `FORECAST`, and their request is
 * never sent (plan decision 13).
 */
export function ProductAnalysisScreen({ productId }: { productId: string }) {
  const { t } = useTranslation();
  // The plan is read first: `useHasForecast` is `true` while the subscription loads, which would fire one Pro request.
  const subscription = useSubscription();
  const planKnown = !subscription.isPending;
  const hasForecast = useHasForecast();
  const pro = planKnown && hasForecast;
  const detailQuery = useReplenishmentDetail(productId, { enabled: pro });
  const settings = useForecastSettings({ enabled: pro });
  // the free header: without the forecast there is no `item`, the catalogue knows the name
  const product = useProductQuery(pro ? null : productId);
  const detail = detailQuery.data;
  const lockedByServer = detailQuery.isError && isApiError(detailQuery.error) && detailQuery.error.status === 402;
  const locked = planKnown && (!hasForecast || lockedByServer);

  // the breadcrumb: the name (else the SKU) once known, the id until then
  useCrumbLabel(detail?.item.name ?? product.data?.name ?? detail?.item.sku ?? product.data?.sku);
  const name = detail?.item.name ?? product.data?.name ?? t('analysis.screens.product.title');
  const sku = detail?.item.sku ?? product.data?.sku;
  const unit = detail?.item.unit ?? product.data?.baseUnitLabel ?? 'szt.';
  const back = hasForecast ? '/supplier/inventory/analysis/replenishment' : '/supplier/inventory/analysis/stock-health';

  const header = (
    <PageHeader
      type='detail'
      title={name}
      subtitle={t('analysis.screens.product.subtitle')}
      status={detail ? <ReplenishmentStatusChip status={detail.item.status} /> : undefined}
      meta={[sku ? <span key='sku' className='type-mono'>{sku}</span> : null, detail?.item.supplier ? <span key='supplier'>{t('analysis.product.supplier', { name: detail.item.supplier.name })}</span> : null]}
      backButton={
        <Link to={back} aria-label={t('analysis.product.back')} className={cn(buttonVariants({ variant: 'ghost', size: 'icon-sm' }), '-my-1 shrink-0 self-center')}>
          <ArrowLeft aria-hidden />
        </Link>
      }
    />
  );

  let proBlocks: React.ReactNode;
  if (!planKnown) proBlocks = <LoadingState preset='card' count={2} />;
  else if (locked) proBlocks = <ProLock title={t('analysis.product.proLock')} />;
  else if (detailQuery.isError) {
    const copy = analysisErrorCopy(t, detailQuery.error);
    proBlocks = <ErrorState type={isApiError(detailQuery.error) && detailQuery.error.status === 404 ? 'notFound' : 'error'} title={copy.title} description={copy.description} onRetry={() => void detailQuery.refetch()} />;
  } else if (!detail) proBlocks = <LoadingState preset='card' count={3} />;
  else {
    proBlocks = (
      <>
        <ForecastBlock detail={detail} />
        <SeasonalityBlock detail={detail} />
        <LeadTimeBlock detail={detail} />
        <ReorderPointBlock detail={detail} overstockWeeks={settings.data?.overstockWeeks ?? null} />
      </>
    );
  }

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      {header}
      <SalesBlock productId={productId} unit={unit} />
      {proBlocks}
      <PurchasePricesBlock productId={productId} />
      {detail && !locked ? <RunsBlock detail={detail} /> : null}
    </div>
  );
}
