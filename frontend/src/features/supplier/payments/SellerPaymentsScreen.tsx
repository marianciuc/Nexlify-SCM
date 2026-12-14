import { CircleCheck, Circle, ExternalLink, FlaskConical, Lock, RefreshCw } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  usePaymentsAccountQuery,
  useRefreshAccountMutation,
  useSimulateOnboardingMutation,
  useStartOnboardingMutation,
  type PaymentsAccountState,
  type PaymentsAccountStatus,
} from '@/api/billing/seller-payments-account';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { useAccessSubject } from '@/lib/access';
import { formatMoney } from '@/lib/format';
import { StateFrame } from '@/patterns';
import { SettingsPage } from '@/patterns/SettingsPage';

import { apiErrorCopy } from '../../buyer/shared/api-error';

const STATUS_TONE: Record<PaymentsAccountState, StatusTone> = {
  NOT_CREATED: 'neutral',
  PENDING: 'info',
  RESTRICTED: 'warning',
  ACTIVE: 'success',
};

/** Where the user goes on Stripe: only a real gateway redirects; the stand's simulation stays in the app. */
export function shouldRedirectToStripe(account: Pick<PaymentsAccountStatus, 'gateway' | 'simulation'> | undefined): boolean {
  return account?.gateway === 'stripe' && !account.simulation;
}

export interface SellerPaymentsScreenProps {
  /** The page was opened with `?refresh=1` (return from Stripe): re-read the account once. */
  refreshOnOpen?: boolean;
}

/** WS-8 Płatności sprzedawcy: Stripe Connect Express onboarding status (`/supplier/payments`). */
export function SellerPaymentsScreen({ refreshOnOpen = false }: SellerPaymentsScreenProps) {
  const { t } = useTranslation();
  const query = usePaymentsAccountQuery();
  const start = useStartOnboardingMutation();
  const refresh = useRefreshAccountMutation();
  const simulate = useSimulateOnboardingMutation();
  const roles = useAccessSubject().roles;
  const canManage = roles.includes('OWN') || roles.includes('CFN');
  const refreshed = React.useRef(false);

  React.useEffect(() => {
    if (!refreshOnOpen || refreshed.current) return;
    refreshed.current = true;
    refresh.mutate();
  }, [refreshOnOpen, refresh]);

  const header = { title: t('supplier.sales.payments.title'), subtitle: t('supplier.sales.payments.subtitle') };
  const account = query.data;

  if (query.isError || !account) {
    return (
      <SettingsPage header={header}>
        <StateFrame
          type={query.isError ? 'error' : 'loading'}
          title={query.isError ? t('supplier.sales.payments.loadError') : undefined}
          onRetry={() => void query.refetch()}
        />
      </SettingsPage>
    );
  }

  const onboard = () =>
    start.mutate(undefined, {
      onSuccess: ({ url }) => {
        if (shouldRedirectToStripe(account)) window.location.assign(url);
      },
    });

  const failure = [start.error, refresh.error, simulate.error].find(Boolean);
  const errorCopy = failure ? apiErrorCopy(t, failure) : null;
  const busy = start.isPending || refresh.isPending || simulate.isPending;
  const checklist: Array<[string, boolean]> = [
    ['detailsSubmitted', account.detailsSubmitted],
    ['chargesEnabled', account.chargesEnabled],
    ['transfersEnabled', account.transfersEnabled],
    ['payoutsEnabled', account.payoutsEnabled],
  ];

  return (
    <SettingsPage
      header={{
        ...header,
        actions: (
          <Button variant='outline' data-testid='payments-refresh' disabled={busy || account.status === 'NOT_CREATED'} onClick={() => refresh.mutate()}>
            <RefreshCw aria-hidden />
            {t('supplier.sales.payments.refresh')}
          </Button>
        ),
      }}
    >
      {account.simulation ? (
        <div data-testid='payments-simulation-note'>
          <Notice tone='warning' icon={FlaskConical} title={t('supplier.sales.payments.simulation.title')} description={t('supplier.sales.payments.simulation.description')} />
        </div>
      ) : null}
      {errorCopy ? <Notice tone='danger' layout='banner' title={errorCopy.title} description={errorCopy.description} /> : null}
      {!canManage ? <InfoNote icon={Lock}>{t('supplier.sales.payments.readOnly')}</InfoNote> : null}

      <Section
        title={t('supplier.sales.payments.accountTitle')}
        description={account.accountId ? t('supplier.sales.payments.accountId', { id: account.accountId }) : t('supplier.sales.payments.noAccount')}
        actions={
          <span data-testid='payments-account-status' data-status={account.status}>
            <StatusChip tone={STATUS_TONE[account.status]} label={t(`supplier.sales.payments.status.${account.status}`)} />
          </span>
        }
        contentClassName='flex flex-col gap-4 p-4'
      >
        <p className='type-body text-muted-foreground'>{t(`supplier.sales.payments.statusHint.${account.status}`)}</p>

        <ul data-testid='payments-checklist' className='flex flex-col gap-2'>
          {checklist.map(([key, done]) => (
            <li key={key} data-done={done} className='type-body flex items-center gap-2'>
              {done ? <CircleCheck aria-hidden className='size-4 text-status-success-fg' /> : <Circle aria-hidden className='size-4 text-muted-foreground' />}
              <span>{t(`supplier.sales.payments.checklist.${key}`)}</span>
              <span className='sr-only'>{done ? t('supplier.sales.payments.done') : t('supplier.sales.payments.todo')}</span>
            </li>
          ))}
        </ul>

        {account.requirementsDue.length > 0 ? (
          <div data-testid='payments-requirements' className='flex flex-col gap-1.5'>
            <h3 className='type-body-strong'>{t('supplier.sales.payments.requirementsTitle')}</h3>
            <ul className='type-caption flex list-disc flex-col gap-1 pl-5 text-muted-foreground'>
              {account.requirementsDue.map((req) => (
                <li key={req} className='type-mono'>
                  {req}
                </li>
              ))}
            </ul>
          </div>
        ) : null}
        {account.disabledReason ? (
          <Notice tone='warning' title={t('supplier.sales.payments.disabledReason')} description={<span className='type-mono'>{account.disabledReason}</span>} />
        ) : null}

        <div className='flex flex-wrap items-center gap-2'>
          {account.status !== 'ACTIVE' ? (
            <Button data-testid='payments-onboarding' disabled={!canManage || busy} onClick={onboard}>
              <ExternalLink aria-hidden />
              {account.status === 'NOT_CREATED' ? t('supplier.sales.payments.connect') : t('supplier.sales.payments.continue')}
            </Button>
          ) : null}
          {account.simulation && account.status !== 'ACTIVE' ? (
            <Button variant='outline' data-testid='payments-simulate' disabled={!canManage || busy || account.status === 'NOT_CREATED'} onClick={() => simulate.mutate()}>
              <FlaskConical aria-hidden />
              {t('supplier.sales.payments.simulate')}
            </Button>
          ) : null}
        </div>
      </Section>

      {account.pendingTransfers > 0 ? (
        <div data-testid='payments-pending-transfers'>
          <Notice
            tone='info'
            title={t('supplier.sales.payments.pendingTitle')}
            description={t('supplier.sales.payments.pending', { count: account.pendingTransfers, amount: formatMoney(account.pendingAmount) })}
          />
        </div>
      ) : null}
    </SettingsPage>
  );
}
