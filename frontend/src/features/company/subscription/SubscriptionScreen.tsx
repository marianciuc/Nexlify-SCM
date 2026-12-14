import { useQueryClient } from '@tanstack/react-query';
import { Check, Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  companyKeys,
  useChangeSubscription,
  usePlanCatalog,
  usePlanUsage,
  useSubscription,
  type ModuleItem,
  type PlanCode,
  type PlanItem,
  type PlanModuleCode,
  type PlanUsage,
  type TransportUsage,
} from '@/api/company';
import { isApiError } from '@/api/http';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { SwitchField } from '@/components/forms';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { transportErrorCopy } from '@/features/transport/transport-errors';
import { vehiclePriceText } from '@/features/transport/VehiclePriceLine';
import { useAccessSubject } from '@/lib/access';
import { formatDate, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';
import { StateFrame } from '@/patterns';
import { SettingsPage } from '@/patterns/SettingsPage';


import { companyError } from '../common';

/** After a change inventory learns the new limits from an event: usage is polled this often, for at most this long. */
export const APPLY_POLL_MS = 1_000;
export const APPLY_MAX_MS = 30_000;

/** What the change should look like in inventory's projection: the chosen plan's limits and the MARKET module. */
interface ApplyTarget {
  plan: PlanItem;
  market: boolean;
  /** The change switched the MARKET module on or off (BUY/SELL permissions follow it). */
  marketToggled: boolean;
}

/**
 * Inventory's projection reports the target: the plan's limits and, when the usage carries it, the MARKET flag
 * (a MARKET-only toggle leaves the limits unchanged).
 */
function changeApplied(usage: PlanUsage, target: ApplyTarget): boolean {
  return (
    usage.maxWarehouses === target.plan.maxWarehouses &&
    usage.maxDocumentsPerMonth === target.plan.maxDocumentsPerMonth &&
    (usage.marketEnabled === undefined || usage.marketEnabled === target.market)
  );
}

/** Success toast; a MARKET toggle adds the note that the new permissions arrive with the next token refresh. */
function notifyChanged(t: (key: string) => string, marketToggled: boolean) {
  toast.success(
    t('company.subscription.changed'),
    marketToggled ? { description: t('company.subscription.marketPermissionsNote') } : undefined
  );
}

/** SCR-813 Plan i moduły (`/company/subscription`): OWN changes the plan and the modules, CFN reads. */
export function SubscriptionScreen() {
  const { t } = useTranslation();
  const subscriptionQuery = useSubscription();
  const catalogQuery = usePlanCatalog();
  const usageQuery = usePlanUsage();
  const change = useChangeSubscription();
  const canChange = useAccessSubject().roles.includes('OWN');
  const queryClient = useQueryClient();
  /** Change inventory has not reported yet ("applying changes"). */
  const [applying, setApplying] = React.useState<ApplyTarget | null>(null);
  const [slow, setSlow] = React.useState(false);
  const usageData = usageQuery.data;

  // Poll the usage (inventory's own projection) until it reports the new limits, bounded.
  React.useEffect(() => {
    if (!applying) return;
    const poll = window.setInterval(() => void queryClient.invalidateQueries({ queryKey: companyKeys.planUsage() }), APPLY_POLL_MS);
    const stop = window.setTimeout(() => {
      setApplying(null);
      setSlow(true);
    }, APPLY_MAX_MS);
    return () => {
      window.clearInterval(poll);
      window.clearTimeout(stop);
    };
  }, [applying, queryClient]);
  React.useEffect(() => {
    if (applying && usageData && changeApplied(usageData, applying)) {
      setApplying(null);
      notifyChanged(t, applying.marketToggled);
    }
  }, [applying, usageData, t]);

  const header = { title: t('company.subscription.title'), subtitle: t('company.subscription.subtitle') };
  const subscription = subscriptionQuery.data;
  const catalog = catalogQuery.data;

  if (subscriptionQuery.isError || catalogQuery.isError || !subscription || !catalog) {
    const failed = subscriptionQuery.isError || catalogQuery.isError;
    return (
      <SettingsPage header={header}>
        <StateFrame
          type={failed ? 'error' : 'loading'}
          title={failed ? t('company.subscription.loadError') : undefined}
          onRetry={() => {
            void subscriptionQuery.refetch();
            void catalogQuery.refetch();
          }}
        />
      </SettingsPage>
    );
  }

  const apply = (plan: PlanCode, modules: PlanModuleCode[]) => {
    setSlow(false);
    change.mutate(
      { plan, modules },
      {
        onSuccess: () => {
          const target = catalog.plans.find((p) => p.code === plan);
          const usage = queryClient.getQueryData<PlanUsage>(companyKeys.planUsage());
          const market = modules.includes('MARKET');
          const wanted = target ? { plan: target, market, marketToggled: market !== subscription.modules.includes('MARKET') } : null;
          // No usage (e.g. 403 for this role) or already applied: nothing to wait for.
          if (!wanted || !usage || changeApplied(usage, wanted)) {
            notifyChanged(t, wanted?.marketToggled ?? false);
          } else setApplying(wanted);
        },
      }
    );
  };
  const toggleModule = (code: PlanModuleCode, enabled: boolean) =>
    apply(
      subscription.plan,
      enabled ? [...new Set([...subscription.modules, code])] : subscription.modules.filter((m) => m !== code)
    );

  const error = change.isError ? subscriptionError(t, change.error) : null;
  const busy = change.isPending || applying !== null;

  return (
    <SettingsPage header={header}>
      {error ? (
        <Notice tone='danger' layout='banner' title={error.title}>
          {error.description}
        </Notice>
      ) : !canChange ? (
        <InfoNote icon={Lock}>{t('company.subscription.readOnly')}</InfoNote>
      ) : null}
      {applying ? (
        <div data-testid='plan-applying' role='status'>
          <InfoNote icon={Lock}>{t('company.subscription.applying')}</InfoNote>
        </div>
      ) : slow ? (
        <div data-testid='plan-applying-slow'>
          <InfoNote icon={Lock}>{t('company.subscription.applyingSlow')}</InfoNote>
        </div>
      ) : null}

      <Section
        title={t('company.subscription.plansTitle')}
        description={t('company.subscription.currentSince', { date: formatDate(subscription.changedAt) })}
        contentClassName='grid gap-3 p-4 md:grid-cols-3'
      >
        {catalog.plans.map((plan) => (
          <PlanCard
            key={plan.code}
            plan={plan}
            current={plan.code === subscription.plan}
            canChange={canChange}
            busy={busy}
            onChoose={() => apply(plan.code, subscription.modules)}
          />
        ))}
      </Section>

      <Section title={t('company.subscription.modulesTitle')} contentClassName='flex flex-col divide-y divide-border'>
        {catalog.modules.map((module) => (
          <ModuleRow
            key={module.code}
            module={module}
            transport={subscription.transport}
            enabled={subscription.modules.includes(module.code)}
            disabled={!canChange || !module.available || busy}
            onToggle={(enabled) => toggleModule(module.code, enabled)}
          />
        ))}
      </Section>

      <Section title={t('company.subscription.usageTitle')} contentClassName='grid gap-4 p-4 md:grid-cols-3'>
        <UsageBar
          id='USERS'
          label={t('company.subscription.usage.users')}
          used={subscription.usedUsers}
          max={subscription.maxUsers}
        />
        {usageQuery.data ? (
          <>
            <UsageBar
              id='WAREHOUSES'
              label={t('company.subscription.usage.warehouses')}
              used={usageQuery.data.warehouses}
              max={subscription.maxWarehouses}
            />
            <UsageBar
              id='DOCUMENTS'
              label={t('company.subscription.usage.documents')}
              used={usageQuery.data.documentsThisMonth}
              max={subscription.maxDocumentsPerMonth}
            />
          </>
        ) : usageQuery.isError ? (
          <p className='type-caption text-muted-foreground md:col-span-2'>{t('company.subscription.usage.unavailable')}</p>
        ) : null}
      </Section>

      <InfoNote icon={Lock}>{t('company.subscription.billingLater')}</InfoNote>
    </SettingsPage>
  );
}

function limitText(t: (key: string) => string, value: number | null): string {
  return value === null ? t('company.subscription.unlimited') : String(value);
}

interface PlanCardProps {
  plan: PlanItem;
  current: boolean;
  canChange: boolean;
  busy: boolean;
  onChoose: () => void;
}

function PlanCard({ plan, current, canChange, busy, onChoose }: PlanCardProps) {
  const { t } = useTranslation();
  const limits: Array<[string, number | null]> = [
    ['users', plan.maxUsers],
    ['warehouses', plan.maxWarehouses],
    ['documents', plan.maxDocumentsPerMonth],
  ];
  return (
    <div
      data-testid={`plan-${plan.code}`}
      data-current={current || undefined}
      className={cn('flex flex-col gap-3 rounded-lg border p-4', current ? 'border-primary bg-accent/30' : 'border-border')}
    >
      <div className='flex items-center justify-between gap-2'>
        <h3 className='type-heading-3'>{t(`company.subscription.planNames.${plan.code}`)}</h3>
        {current ? <Badge>{t('company.subscription.currentBadge')}</Badge> : null}
      </div>
      <p className='type-heading-2'>
        {plan.pricePln} {t('company.subscription.perMonth')}
      </p>
      <ul className='type-body flex flex-col gap-1 text-muted-foreground'>
        {limits.map(([key, value]) => (
          <li key={key}>{t(`company.subscription.limits.${key}`, { value: limitText(t, value) })}</li>
        ))}
        {plan.features.map((feature) => (
          <li key={feature} className='flex items-center gap-1.5'>
            <Check aria-hidden className='size-3.5 text-foreground' />
            {t(`company.subscription.features.${feature}`)}
          </li>
        ))}
      </ul>
      {canChange && !current ? (
        <Button variant='outline' className='mt-auto' disabled={busy} onClick={onChoose}>
          {t('company.subscription.choose')}
        </Button>
      ) : null}
    </div>
  );
}

/** A refused TRANSPORT switch-off (409 PLAN_DOWNGRADE_BLOCKED, module TRANSPORT) has its own copy: it names trips, not limits. */
function subscriptionError(t: ReturnType<typeof useTranslation>['t'], error: unknown) {
  if (isApiError(error) && error.code === 'PLAN_DOWNGRADE_BLOCKED' && error.extra.module === 'TRANSPORT') {
    const { title, description } = transportErrorCopy(t, error);
    return { title, description };
  }
  return companyError(t, error);
}

interface ModuleRowProps {
  module: ModuleItem;
  transport?: TransportUsage | null;
  enabled: boolean;
  disabled: boolean;
  onToggle: (enabled: boolean) => void;
}

function ModuleRow({ module, transport, enabled, disabled, onToggle }: ModuleRowProps) {
  const { t } = useTranslation();
  const perVehicle = module.code === 'TRANSPORT' ? module.pricePlnPerVehicle : null;
  return (
    <div data-testid={`module-${module.code}`} className='flex flex-wrap items-center justify-between gap-3 px-4 py-3'>
      <SwitchField
        label={t(`company.subscription.modules.${module.code}.name`)}
        description={`${t(`company.subscription.modules.${module.code}.description`)} · ${t(`company.subscription.pricing.${module.pricing}`)}`}
        checked={enabled}
        disabled={disabled}
        onCheckedChange={onToggle}
      />
      {perVehicle != null ? (
        <p data-testid='transport-price' className='type-caption basis-full text-muted-foreground'>
          {enabled
            ? vehiclePriceText(t, transport?.activeVehicles, perVehicle, transport?.monthlyPln)
            : t('transport.price.perVehicle', { price: formatMoney(perVehicle, { trimZeros: true }) })}
        </p>
      ) : null}
      {module.available ? null : <Badge variant='secondary'>{t('company.subscription.soon')}</Badge>}
    </div>
  );
}

function UsageBar({ id, label, used, max }: { id: string; label: string; used: number; max: number | null }) {
  const { t } = useTranslation();
  const percent = max === null || max === 0 ? 0 : Math.min(100, Math.round((used / max) * 100));
  return (
    <div data-testid={`usage-${id}`} className='flex flex-col gap-1.5'>
      <div className='flex items-baseline justify-between gap-2'>
        <span className='type-body'>{label}</span>
        <span className='type-caption text-muted-foreground'>
          {max === null
            ? `${used} · ${t('company.subscription.unlimited')}`
            : t('company.subscription.usage.of', { used, max })}
        </span>
      </div>
      {max === null ? null : <Progress value={percent} aria-label={label} className={cn(percent >= 100 && '[&>*]:bg-destructive')} />}
    </div>
  );
}

