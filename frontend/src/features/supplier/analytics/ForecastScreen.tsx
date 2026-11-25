import { TrendingUp } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isScenario } from '@/api/fixture-scenario';
import { ChartCard } from '@/components/charts/ChartCard';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { DashboardPage } from '@/patterns/DashboardPage';

import { ReportsNav } from '../common/sales';

/**
 * SCR-225 Prognoza popytu (COULD, 🗓️): placeholder with the layout of the future chart (confidence band).
 * `?scenario=unavailable` shows the S1 frame. 84: .01 Wróć → back.
 */
export function ForecastScreen() {
  const { t } = useTranslation();
  const s1 = isScenario('unavailable');
  return (
    <DashboardPage
      header={{
        eyebrow: <BackLink to='/supplier/profit'>{t('supplier.sales.forecast.back')}</BackLink>,
        title: t('supplier.sales.forecast.title'),
        subtitle: t('supplier.sales.forecast.subtitle'),
      }}
      above={
        <>
          <ReportsNav />
          <Notice tone={s1 ? 'warning' : 'info'} layout='banner' title={t('supplier.sales.forecast.banner.title')}>
            {t(s1 ? 'supplier.sales.forecast.banner.textS1' : 'supplier.sales.forecast.banner.text')}
          </Notice>
        </>
      }
    >
      <Section>
        <ChartCard
          title={t('supplier.sales.forecast.chart.title', { product: 'Folia stretch 23 µm, 500 mm, 2,4 kg' })}
          description={t('supplier.sales.forecast.chart.description')}
          empty
          emptyIcon={TrendingUp}
          emptyTitle={t('supplier.sales.forecast.chart.emptyTitle')}
          emptyText={t('supplier.sales.forecast.chart.emptyText')}
          className='max-w-none shadow-none'
        />
      </Section>
    </DashboardPage>
  );
}
