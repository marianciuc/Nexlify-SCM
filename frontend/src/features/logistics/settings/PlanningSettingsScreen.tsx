import { Info } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { usePlanningSettingsQuery } from '@/api/logistics';
import { InfoNote } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { formatNumber } from '@/lib/format';
import { SettingsPage, StateFrame } from '@/patterns';

import { useLogisticsFormat } from '../shared/format';

/** SCR-418 Ustawienia planowania (/logistics/settings): margin m, d_share, ŝ, run time, cut-off — read only (82). */
export function PlanningSettingsScreen() {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const query = usePlanningSettingsQuery();
  const s = query.data;

  return (
    <SettingsPage
      header={{
        eyebrow: <BackLink to='/logistics/reports'>{t('logistics.planSettings.back')}</BackLink>,
        title: t('logistics.planSettings.title'),
        subtitle: t('logistics.planSettings.subtitle'),
      }}
    >
      {query.isLoading ? (
        <StateFrame type='loading' loadingPreset='card' loadingCount={1} />
      ) : query.isError || !s ? (
        <StateFrame type='error' onRetry={() => void query.refetch()} />
      ) : (
        <>
          <Section title={t('logistics.planSettings.section')}>
            <KeyValueList
              items={[
                { id: 'run', label: t('logistics.planSettings.runTime'), value: t('logistics.planSettings.runTimeValue', { time: s.runTime }) },
                { id: 'cutoff', label: t('logistics.planSettings.cutOff'), value: s.cutOff },
                { id: 'm', label: t('logistics.planSettings.margin'), value: fmt.percent(s.margin) },
                { id: 'd', label: t('logistics.planSettings.dShare'), value: fmt.percent(s.dShare) },
                { id: 's', label: t('logistics.planSettings.fill'), value: formatNumber(s.forecastFill, { minimumFractionDigits: 2 }) },
                {
                  id: 'limit',
                  label: t('logistics.planSettings.timeLimit'),
                  value: t('logistics.planSettings.timeLimitValue', { value: s.timeLimitS }),
                },
              ]}
            />
          </Section>
          <InfoNote icon={Info}>{t('logistics.planSettings.formula')}</InfoNote>
        </>
      )}
    </SettingsPage>
  );
}
