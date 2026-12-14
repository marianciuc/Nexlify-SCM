import { zodResolver } from '@hookform/resolvers/zod';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import { useCrewRatesQuery, usePlanningSettingsQuery, useSaveCrewRatesMutation, type CrewRatesInput } from '@/api/logistics';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { FormFieldNumber } from '@/components/forms/common';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { toast } from '@/components/overlays';
import { Button } from '@/components/ui/button';
import { Form } from '@/components/ui/form';
import { HistoryPanel } from '@/features/transport/history/HistoryPanel';
import { SelfDeliverySettings } from '@/features/transport/settings/SelfDeliverySettings';
import { apiErrorCopy, type ApiErrorCopy } from '@/lib/api-error-copy';
import { formatNumber } from '@/lib/format';
import { SettingsPage, StateFrame } from '@/patterns';

import { useIsPartnerWorkspace, useLogisticsPath } from '../shared/base';
import { useLogisticsFormat } from '../shared/format';

/** Backend ranges of the crew rates (PUT `/planning/settings/crew-rates`). */
const CREW_RATE_LIMITS = {
  overnightAllowance: { min: 0, max: 100_000, decimals: 2 },
  secondDriverPerHour: { min: 0, max: 10_000, decimals: 2 },
  overtimeFactor: { min: 1, max: 5, decimals: 3 },
} as const satisfies Record<keyof CrewRatesInput, { min: number; max: number; decimals: number }>;

type CrewField = keyof CrewRatesInput;
const CREW_FIELDS = Object.keys(CREW_RATE_LIMITS) as CrewField[];

const hasAtMostDecimals = (value: number, decimals: number) => {
  const scaled = value * 10 ** decimals;
  return Math.abs(scaled - Math.round(scaled)) < 1e-6;
};

function makeCrewSchema(t: (key: string, options?: Record<string, unknown>) => string) {
  const field = (name: CrewField) => {
    const { min, max, decimals } = CREW_RATE_LIMITS[name];
    const range = t('logistics.planSettings.crew.validation.range', { min: formatNumber(min), max: formatNumber(max) });
    return z
      .number({ message: t('logistics.planSettings.crew.validation.required') })
      .min(min, range)
      .max(max, range)
      .refine(v => hasAtMostDecimals(v, decimals), t('logistics.planSettings.crew.validation.decimals', { n: decimals }));
  };
  return z.object({
    overnightAllowance: field('overnightAllowance'),
    secondDriverPerHour: field('secondDriverPerHour'),
    overtimeFactor: field('overtimeFactor'),
  });
}

/** SCR-418 «Stawki załogi»: editable economics of the EU 561 remedies, applied from the next planning run. */
export function CrewRatesSection() {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const query = useCrewRatesQuery();
  const save = useSaveCrewRatesMutation();
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);
  const schema = React.useMemo(() => makeCrewSchema(t), [t]);
  const form = useForm<CrewRatesInput>({ resolver: zodResolver(schema) });
  const data = query.data;

  React.useEffect(() => {
    if (data)
      form.reset({
        overnightAllowance: data.overnightAllowance,
        secondDriverPerHour: data.secondDriverPerHour,
        overtimeFactor: data.overtimeFactor,
      });
  }, [data, form]);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      await save.mutateAsync(values);
      toast.success(t('logistics.planSettings.crew.toast'));
    } catch (e) {
      // ProblemDetail field errors land under their fields; the rest goes to the Alert above the form.
      if (isApiError(e))
        e.errors.forEach(fe => {
          if (fe.field && (CREW_FIELDS as string[]).includes(fe.field))
            form.setError(fe.field as CrewField, { message: fe.message });
        });
      setError(
        apiErrorCopy(t, e, {
          scope: 'logistics.planSettings.crew.errors',
          generic: {
            title: 'logistics.planSettings.crew.errors.generic.title',
            description: 'logistics.planSettings.crew.errors.generic.description',
            descriptionWithId: 'logistics.planSettings.crew.errors.generic.descriptionWithId',
          },
        })
      );
    }
  });

  return (
    <Form {...form}>
      <form noValidate onSubmit={e => void submit(e)}>
        <Section
          title={t('logistics.planSettings.crew.title')}
          description={t('logistics.planSettings.crew.description')}
          footer={
            data ? (
              <div className='flex w-full flex-wrap items-center justify-between gap-3'>
                <span className='type-caption text-muted-foreground'>
                  {data.updatedAt
                    ? t('logistics.planSettings.crew.updatedAt', { time: fmt.runTime(data.updatedAt) })
                    : t('logistics.planSettings.crew.defaults')}
                </span>
                <Button type='submit' loading={save.isPending} disabled={save.isPending}>
                  {t('logistics.planSettings.crew.submit')}
                </Button>
              </div>
            ) : undefined
          }
        >
          {query.isLoading ? (
            <StateFrame type='loading' size='section' loadingPreset='row' loadingCount={3} />
          ) : query.isError || !data ? (
            <StateFrame
              type='error'
              size='section'
              title={t('logistics.planSettings.crew.loadError')}
              onRetry={() => void query.refetch()}
            />
          ) : (
            <div className='flex flex-col gap-4'>
              {error ? <Notice tone='danger' title={error.title} description={error.description} /> : null}
              <div className='grid gap-4 sm:grid-cols-3'>
                <FormFieldNumber
                  control={form.control}
                  name='overnightAllowance'
                  label={t('logistics.planSettings.crew.overnightAllowance')}
                  description={t('logistics.planSettings.crew.overnightAllowanceHint')}
                  suffix='zł'
                  step='0.01'
                  min={CREW_RATE_LIMITS.overnightAllowance.min}
                  max={CREW_RATE_LIMITS.overnightAllowance.max}
                />
                <FormFieldNumber
                  control={form.control}
                  name='secondDriverPerHour'
                  label={t('logistics.planSettings.crew.secondDriverPerHour')}
                  description={t('logistics.planSettings.crew.secondDriverPerHourHint')}
                  suffix={t('logistics.planSettings.crew.perHour')}
                  step='0.01'
                  min={CREW_RATE_LIMITS.secondDriverPerHour.min}
                  max={CREW_RATE_LIMITS.secondDriverPerHour.max}
                />
                <FormFieldNumber
                  control={form.control}
                  name='overtimeFactor'
                  label={t('logistics.planSettings.crew.overtimeFactor')}
                  description={t('logistics.planSettings.crew.overtimeFactorHint')}
                  suffix='×'
                  step='0.001'
                  min={CREW_RATE_LIMITS.overtimeFactor.min}
                  max={CREW_RATE_LIMITS.overtimeFactor.max}
                />
              </div>
            </div>
          )}
        </Section>
      </form>
    </Form>
  );
}

/** The planning rules of a partner fleet (fixed by the backend; the platform optimizer parameters are not shown to it). */
function PartnerPlanningRules() {
  const { t } = useTranslation();
  return (
    <Section title={t('logistics.planSettings.partner.title')} description={t('logistics.planSettings.partner.description')}>
      <KeyValueList
        data-testid='partner-planning-rules'
        items={[
          { id: 'mode', label: t('logistics.planSettings.partner.mode'), value: t('logistics.planSettings.partner.modeValue') },
          { id: 'limit', label: t('logistics.planSettings.timeLimit'), value: t('logistics.planSettings.timeLimitValue', { value: 10 }) },
          { id: 'pool', label: t('logistics.planSettings.partner.pool'), value: t('logistics.planSettings.partner.poolValue', { n: 80 }) },
          { id: 'rate', label: t('logistics.planSettings.partner.rate'), value: t('logistics.planSettings.partner.rateValue', { n: 2 }) },
        ]}
      />
    </Section>
  );
}

/**
 * SCR-418 Ustawienia planowania (/logistics/settings): margin m, d_share, ŝ, run time, cut-off — read only (82);
 * crew rates of the EU 561 remedies are editable in {@link CrewRatesSection}.
 */
export function PlanningSettingsScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const partner = useIsPartnerWorkspace();
  const fmt = useLogisticsFormat();
  // Stays disabled for a partner scope (403 by design): the partner card above replaces the platform parameters.
  const query = usePlanningSettingsQuery();
  const s = query.data;

  return (
    <SettingsPage
      header={{
        eyebrow: <BackLink to={lp('/reports')}>{t('logistics.planSettings.back')}</BackLink>,
        title: t('logistics.planSettings.title'),
        subtitle: partner ? t('logistics.planSettings.subtitlePartner') : t('logistics.planSettings.subtitle'),
      }}
    >
      {partner ? (
        <PartnerPlanningRules />
      ) : query.isLoading ? (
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
      <CrewRatesSection />
      {/* WS-6 §5.12: "Dostawa własna na rynku" exists for a partner fleet only (the platform has no seller zone) */}
      {partner ? <SelfDeliverySettings /> : null}
      <HistoryPanel types={['PARAMS', 'CREW_RATES', 'SELF_DELIVERY']} />
    </SettingsPage>
  );
}
