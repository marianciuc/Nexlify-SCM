import { Check, Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useChangeSubscription,
  usePlanCatalog,
  usePlanUsage,
  useSubscription,
  type ModuleItem,
  type PlanCode,
  type PlanItem,
  type PlanModuleCode,
} from '@/api/company';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { SwitchField } from '@/components/forms';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { useAccessSubject } from '@/lib/access';
import { formatDate } from '@/lib/format';
import { cn } from '@/lib/utils';
import { StateFrame } from '@/patterns';
import { SettingsPage } from '@/patterns/SettingsPage';

import { companyError } from '../common';

/** SCR-813 Plan i moduły (`/company/subscription`): OWN changes the plan and the modules, CFN reads. */
export function SubscriptionScreen() {
  const { t } = useTranslation();
  const subscriptionQuery = useSubscription();
  const catalogQuery = usePlanCatalog();
  const usageQuery = usePlanUsage();
  const change = useChangeSubscription();
  const canChange = useAccessSubject().roles.includes('OWN');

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
    change.mutate({ plan, modules }, { onSuccess: () => toast.success(t('company.subscription.changed')) });
  };
  const toggleModule = (code: PlanModuleCode, enabled: boolean) =>
    apply(
      subscription.plan,
      enabled ? [...new Set([...subscription.modules, code])] : subscription.modules.filter((m) => m !== code)
    );

  const error = change.isError ? companyError(t, change.error) : null;

  return (
    <SettingsPage header={header}>
      {error ? (
        <Notice tone='danger' layout='banner' title={error.title}>
          {error.description}
        </Notice>
      ) : !canChange ? (
        <InfoNote icon={Lock}>{t('company.subscription.readOnly')}</InfoNote>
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
            busy={change.isPending}
            onChoose={() => apply(plan.code, subscription.modules)}
          />
        ))}
      </Section>

      <Section title={t('company.subscription.modulesTitle')} contentClassName='flex flex-col divide-y divide-border'>
        {catalog.modules.map((module) => (
          <ModuleRow
            key={module.code}
            module={module}
            enabled={subscription.modules.includes(module.code)}
            disabled={!canChange || !module.available || change.isPending}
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
        <h3 className='type-heading-3'>{plan.code.replace('_', ' ')}</h3>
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

interface ModuleRowProps {
  module: ModuleItem;
  enabled: boolean;
  disabled: boolean;
  onToggle: (enabled: boolean) => void;
}

function ModuleRow({ module, enabled, disabled, onToggle }: ModuleRowProps) {
  const { t } = useTranslation();
  return (
    <div data-testid={`module-${module.code}`} className='flex flex-wrap items-center justify-between gap-3 px-4 py-3'>
      <SwitchField
        label={t(`company.subscription.modules.${module.code}.name`)}
        description={`${t(`company.subscription.modules.${module.code}.description`)} · ${t(`company.subscription.pricing.${module.pricing}`)}`}
        checked={enabled}
        disabled={disabled}
        onCheckedChange={onToggle}
      />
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

