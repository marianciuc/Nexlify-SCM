import { Link } from '@tanstack/react-router';
import { ArrowRight, CircleCheck, CircleDashed, Clock, Lock, type LucideIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { CompanyVerificationStatus } from '@/api/account';
import {
  useCompanyAddressesQuery,
  useCompanyProfileQuery,
  useCompanyVerificationQuery,
  useEmployeesQuery,
} from '@/api/company';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { StatusChip, type StatusTone } from '@/components/status';
import { buttonVariants } from '@/components/ui/button-variants';
import { Progress } from '@/components/ui/progress';
import { useAccessSubject, can } from '@/lib/access';
import { formatDate, formatDateTime } from '@/lib/format';
import { DashboardPage, StateFrame } from '@/patterns';

interface Step {
  id: 'profile' | 'verification' | 'locations' | 'team' | 'firstOrder' | 'firstOffer';
  done: boolean;
  chip: { tone: StatusTone; icon: LucideIcon; label: string };
  to: string;
  search?: Record<string, string>;
  /** Locked steps (after verification) get a ghost button, like in the Figma frame. */
  locked?: boolean;
}

const VERIFICATION_CHIP: Record<CompanyVerificationStatus, { tone: StatusTone; icon: LucideIcon; key: string }> = {
  NOT_VERIFIED: { tone: 'neutral', icon: CircleDashed, key: 'todo' },
  PENDING: { tone: 'warning', icon: Clock, key: 'inReview' },
  VERIFIED: { tone: 'success', icon: CircleCheck, key: 'done' },
  REJECTED: { tone: 'danger', icon: CircleDashed, key: 'rejected' },
  REVERIFICATION_DUE: { tone: 'warning', icon: Clock, key: 'reverification' },
  BLOCKED: { tone: 'danger', icon: Lock, key: 'blocked' },
};

/** SCR-801 Pierwsze kroki — onboarding checklist with progress (`/company/onboarding`, OWN). */
export function OnboardingScreen() {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const verificationQuery = useCompanyVerificationQuery();
  const profileQuery = useCompanyProfileQuery();
  const addressesQuery = useCompanyAddressesQuery();
  const employeesQuery = useEmployeesQuery();

  const queries = [verificationQuery, profileQuery, addressesQuery, employeesQuery];
  const verification = verificationQuery.data;
  const profile = profileQuery.data;
  const header = {
    title: t('company.onboarding.title'),
    subtitle: t('company.onboarding.subtitle'),
    status: verification ? <StatusChip machine='kyb' status={verification.status} size='md' /> : undefined,
  };

  if (queries.some((q) => q.isError)) {
    return (
      <DashboardPage header={header}>
        <StateFrame type='error' title={t('company.onboarding.loadError')} onRetry={() => queries.forEach((q) => void q.refetch())} />
      </DashboardPage>
    );
  }
  if (!verification || !profile || !addressesQuery.data || !employeesQuery.data) {
    return (
      <DashboardPage header={header}>
        <StateFrame type='loading' loadingPreset='card' loadingCount={3} />
      </DashboardPage>
    );
  }

  const status = verification.status;
  const verified = status === 'VERIFIED';
  const locations = addressesQuery.data.length;
  const people = employeesQuery.data.filter((e) => e.status !== 'DEACTIVATED').length;
  const profileDone = Boolean(profile.name && profile.address && profile.invoiceEmail && profile.bank.iban);
  const sells = profile.capabilities.includes('SELL');
  const chip = (key: string, tone: StatusTone, icon: LucideIcon, options?: Record<string, unknown>) => ({
    tone,
    icon,
    label: t(`company.onboarding.chip.${key}`, options),
  });
  const todo = chip('todo', 'neutral', CircleDashed);
  const done = chip('done', 'success', CircleCheck);
  const verificationChip = VERIFICATION_CHIP[status];

  const steps: Step[] = [
    { id: 'profile', done: profileDone, chip: profileDone ? done : todo, to: '/company/profile' },
    {
      id: 'verification',
      done: verified,
      chip: chip(verificationChip.key, verificationChip.tone, verificationChip.icon),
      to: '/company/verification',
    },
    {
      id: 'locations',
      done: locations > 0,
      chip: locations > 0 ? chip('locations', 'success', CircleCheck, { count: locations }) : todo,
      to: '/company/locations',
    },
    {
      id: 'team',
      done: people > 1,
      chip: people > 1 ? chip('people', 'success', CircleCheck, { count: people }) : todo,
      to: '/company/users',
    },
    // The last step depends on the capability: sellers publish the first offer (84 SCR-801.05 → SCR-206),
    // buyers place the first order from the catalogue (Figma frame of the BUY-only demo company).
    sells
      ? {
          id: 'firstOffer',
          done: false,
          chip: verified ? todo : chip('afterVerification', 'muted', Lock),
          to: '/supplier/catalog/new',
          search: { step: 'find' },
          locked: !verified,
        }
      : {
          id: 'firstOrder',
          // The demo company already buys (ZAM/2026/11/0142) once it is verified.
          done: verified,
          chip: verified ? done : chip('afterVerification', 'muted', Lock),
          to: '/buyer/catalog',
          locked: !verified,
        },
  ];
  const doneCount = steps.filter((s) => s.done).length;
  const allDone = doneCount === steps.length;

  let alert: React.ReactNode = null;
  if (allDone) {
    alert = (
      <Notice tone='success' layout='banner' title={t('company.onboarding.banner.done.title')}>
        {t('company.onboarding.banner.done.text')}
      </Notice>
    );
  } else if (status === 'PENDING') {
    alert = (
      <Notice tone='info' title={t('company.onboarding.alert.pending.title')}>
        {t('company.onboarding.alert.pending.text', { date: verification.submittedAt ? formatDateTime(verification.submittedAt) : '—' })}
      </Notice>
    );
  } else if (status === 'NOT_VERIFIED') {
    alert = (
      <Notice tone='warning' title={t('company.onboarding.alert.notVerified.title')}>
        {t('company.onboarding.alert.notVerified.text')}
      </Notice>
    );
  } else if (status === 'REJECTED') {
    alert = (
      <Notice tone='danger' title={t('company.onboarding.alert.rejected.title')}>
        {t('company.onboarding.alert.rejected.text', { reason: verification.rejectionReason ?? '' })}
      </Notice>
    );
  } else if (status === 'REVERIFICATION_DUE') {
    alert = (
      <Notice tone='warning' title={t('company.onboarding.alert.reverification.title')}>
        {t('company.onboarding.alert.reverification.text', { date: formatDate(verification.reverificationDueAt) })}
      </Notice>
    );
  } else if (status === 'BLOCKED') {
    alert = (
      <Notice tone='danger' title={t('company.onboarding.alert.blocked.title')}>
        {t('company.onboarding.alert.blocked.text')}
      </Notice>
    );
  }

  return (
    <DashboardPage header={header}>
      <Section>
        <div className='flex flex-col gap-1.5'>
          <div className='flex items-start gap-2 type-caption'>
            <span id='onboarding-progress' className='flex-1 text-muted-foreground'>
              {t('company.onboarding.progressLabel')}
            </span>
            <span className='type-caption-strong text-foreground'>{t('company.onboarding.progressValue', { done: doneCount, total: steps.length })}</span>
          </div>
          <Progress value={(doneCount / steps.length) * 100} aria-labelledby='onboarding-progress' className='h-2 bg-muted' />
        </div>
      </Section>
      {alert}
      <ul aria-label={t('company.onboarding.stepsLabel')} className='grid grid-cols-1 gap-4 md:grid-cols-2'>
        {steps.map((step) => {
          // Steps that lead to another workspace are plain text when the user cannot open it.
          const reachable = can(subject, `route:${step.to}`);
          return (
            <li key={step.id} data-step={step.id} data-done={step.done || undefined} className='flex min-w-0'>
              <Section title={t(`company.onboarding.steps.${step.id}.title`)} className='w-full' contentClassName='flex flex-col items-start gap-3 pt-3'>
                <p className='type-body text-muted-foreground'>{t(`company.onboarding.steps.${step.id}.text`)}</p>
                <StatusChip tone={step.chip.tone} icon={step.chip.icon} label={step.chip.label} />
                {reachable ? (
                  <Link to={step.to} search={step.search as never} className={buttonVariants({ variant: step.locked ? 'ghost' : 'outline' })}>
                    <ArrowRight aria-hidden />
                    {t(`company.onboarding.steps.${step.id}.action`)}
                  </Link>
                ) : null}
              </Section>
            </li>
          );
        })}
      </ul>
    </DashboardPage>
  );
}
