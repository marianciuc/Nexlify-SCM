import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePlatformSettingsQuery } from '@/api/platform/admin-ops-queries';
import type { PlatformSettings } from '@/api/platform/admin-ops-types';
import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/features/logistics/shared/BackLink';
import { formatMoney, formatNumber } from '@/lib/format';
import { SettingsPage, StateFrame } from '@/patterns';

const pct = (v: number) => `${formatNumber(v, { maximumFractionDigits: 1, minimumFractionDigits: Number.isInteger(v) ? 0 : 1 })} %`;
const pct1 = (v: number) => `${formatNumber(v, { maximumFractionDigits: 1, minimumFractionDigits: 1 })}`;
const fraction = (v: number) => formatNumber(v, { minimumFractionDigits: 2, maximumFractionDigits: 2 });

function useGroups(s: PlatformSettings | undefined): { left: Array<{ title: string; items: KeyValueItem[] }>; right: Array<{ title: string; items: KeyValueItem[] }> } | null {
  const { t } = useTranslation();
  return React.useMemo(() => {
    if (!s) return null;
    const hours = (count: number) => t('admin.platformSettings.hours', { count });
    return {
      left: [
        {
          title: t('admin.platformSettings.tariff.title'),
          items: [
            { id: 'm', label: t('admin.platformSettings.tariff.margin'), value: pct(s.tariff.marginPct) },
            { id: 'd', label: t('admin.platformSettings.tariff.dShare'), value: fraction(s.tariff.dShare) },
            { id: 's', label: t('admin.platformSettings.tariff.fill'), value: fraction(s.tariff.expectedFill) },
            {
              id: 'base',
              label: t('admin.platformSettings.tariff.baseRate'),
              value: t('admin.platformSettings.tariff.baseRateValue', {
                km: formatMoney(s.tariff.baseRatePerKm),
                hour: formatMoney(s.tariff.baseRatePerHour, { trimZeros: true }),
              }),
            },
          ],
        },
        {
          title: t('admin.platformSettings.commissions.title'),
          items: [
            { id: 'def', label: t('admin.platformSettings.commissions.default'), value: `${pct1(s.commissions.defaultRatePct)} %` },
            {
              id: 'range',
              label: t('admin.platformSettings.commissions.range'),
              value: `${pct1(s.commissions.minRatePct)}–${pct1(s.commissions.maxRatePct)} %`,
            },
            {
              id: 'inv',
              label: t('admin.platformSettings.commissions.invoicing'),
              value: t('admin.platformSettings.commissions.invoicingValue', { day: s.commissions.invoicingDay }),
            },
          ],
        },
      ],
      right: [
        {
          title: t('admin.platformSettings.risk.title'),
          items: [
            { id: 'r3', label: t('admin.platformSettings.risk.r3'), value: t('admin.platformSettings.risk.r3Value', { n: s.risk.r3AmountMultiplier }) },
            {
              id: 'r6',
              label: t('admin.platformSettings.risk.r6'),
              value: t('admin.platformSettings.risk.r6Value', { count: s.risk.r6OverdueInvoices, days: s.risk.r6OverdueDays }),
            },
            { id: 'r7', label: t('admin.platformSettings.risk.r7'), value: t('admin.platformSettings.risk.r7Value', { days: s.risk.r7IbanChangeDays }) },
            { id: 'sla', label: t('admin.platformSettings.risk.sla'), value: hours(s.risk.reviewSlaHours) },
            { id: 'auto', label: t('admin.platformSettings.risk.autoCancel'), value: hours(s.risk.autoCancelHours) },
          ],
        },
        {
          title: t('admin.platformSettings.operations.title'),
          items: [
            { id: 'cut', label: t('admin.platformSettings.operations.cutoff'), value: s.operations.orderCutoff },
            { id: 'vrp', label: t('admin.platformSettings.operations.vrp'), value: s.operations.vrpRun },
            {
              id: 'kyb',
              label: t('admin.platformSettings.operations.reverify'),
              value: t('admin.platformSettings.operations.reverifyValue', { count: s.operations.kybReverifyMonths }),
            },
          ],
        },
      ],
    };
  }, [s, t]);
}

/** SCR-732 Ustawienia platformy (Figma 111:8268): read-only project parameters; "← Pulpit" = SCR-732.01. */
export function PlatformSettingsScreen() {
  const { t } = useTranslation();
  const query = usePlatformSettingsQuery();
  const groups = useGroups(query.data);
  const column = (list: Array<{ title: string; items: KeyValueItem[] }>) => (
    <div className='flex min-w-0 flex-col gap-6'>
      {list.map((g) => (
        <Section key={g.title} title={g.title} contentClassName='px-5 pt-3 pb-5'>
          <KeyValueList items={g.items} />
        </Section>
      ))}
    </div>
  );

  return (
    <SettingsPage
      header={{
        eyebrow: <BackLink to='/admin'>{t('admin.platformSettings.back')}</BackLink>,
        title: t('admin.platformSettings.title'),
        subtitle: t('admin.platformSettings.subtitle'),
      }}
    >
      {groups ? (
        <div className='grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-2'>
          {column(groups.left)}
          {column(groups.right)}
        </div>
      ) : (
        <StateFrame
          type={query.isError ? 'error' : 'loading'}
          size='section'
          loadingPreset='card'
          loadingCount={2}
          title={query.isError ? t('admin.platformSettings.loadError') : undefined}
          onRetry={() => void query.refetch()}
        />
      )}
    </SettingsPage>
  );
}
