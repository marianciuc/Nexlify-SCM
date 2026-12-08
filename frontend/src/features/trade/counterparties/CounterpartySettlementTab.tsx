import { Link } from '@tanstack/react-router';
import { ArrowRight } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/billing/invoice-money';
import { useCounterpartySettlement } from '@/api/billing/settlements';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { formatMoney } from '@/lib/format';

import { FINANCE_PATHS } from '../../settlements/finance-paths';

/**
 * SCR-T03 tab "Rozrachunki": the balance of the counterparty, what is overdue and since when, and the way to its full
 * settlements screen (SCR-F06). Not rendered (and nothing asked of billing) without `finance.read`.
 */
export function CounterpartySettlementTab({ counterpartyId }: { counterpartyId: string }) {
  const canRead = useCan('finance.read');
  return canRead ? <SettlementSummary counterpartyId={counterpartyId} /> : null;
}

function SettlementSummary({ counterpartyId }: { counterpartyId: string }) {
  const { t } = useTranslation();
  const query = useCounterpartySettlement(counterpartyId);
  const summary = query.data?.summary;
  // a counterparty without a single settlement document has no balance row: that is "nothing yet", not a failure
  const none = query.isError && isApiError(query.error) && query.error.status === 404;

  const link = (
    <Button asChild variant='outline' size='sm'>
      <Link to={FINANCE_PATHS.counterparty(counterpartyId)}>
        {t('settlement.counterpartyTab.open')}
        <ArrowRight aria-hidden />
      </Link>
    </Button>
  );

  let body: React.ReactNode = null;
  if (query.isLoading) {
    body = <p className='type-body text-muted-foreground'>{t('settlement.payment.alloc.loading')}</p>;
  } else if (query.isError && !none) {
    body = (
      <Notice
        tone='danger'
        layout='inline'
        title={t('settlement.counterpartyTab.loadError')}
        action={
          <Button type='button' size='sm' variant='outline' onClick={() => void query.refetch()}>
            {t('settlement.payment.retry')}
          </Button>
        }
      />
    );
  } else if (none || !summary) {
    body = <p className='type-body text-muted-foreground'>{t('settlement.counterpartyTab.empty')}</p>;
  } else {
    const net = toGrosze(summary.net) ?? 0n;
    const receivableOverdue = (toGrosze(summary.receivableOverdue) ?? 0n) > 0n;
    const payableOverdue = (toGrosze(summary.payableOverdue) ?? 0n) > 0n;
    const days = summary.oldestOverdueDays ?? 0;
    const items: KeyValueItem[] = [
      {
        id: 'net',
        label: t('settlement.counterpartyTab.net'),
        value: (
          <span>
            {formatMoney(summary.net)}
            {net === 0n ? null : (
              <span className='type-caption block text-muted-foreground'>
                {t(net > 0n ? 'settlement.settlements.counterparties.owesUs' : 'settlement.settlements.counterparties.weOwe')}
              </span>
            )}
          </span>
        ),
        total: true,
      },
      ...(receivableOverdue ? [{ id: 'receivableOverdue', label: t('settlement.counterpartyTab.receivableOverdue'), value: formatMoney(summary.receivableOverdue) }] : []),
      ...(payableOverdue ? [{ id: 'payableOverdue', label: t('settlement.counterpartyTab.payableOverdue'), value: formatMoney(summary.payableOverdue) }] : []),
      ...(days > 0
        ? [{ id: 'oldest', label: t('settlement.counterpartyTab.oldest'), value: t('settlement.days', { count: days }) }]
        : []),
    ];
    body = (
      <>
        <KeyValueList items={items} />
        {receivableOverdue || payableOverdue || days > 0 ? null : <p className='type-caption text-muted-foreground'>{t('settlement.counterpartyTab.noOverdue')}</p>}
      </>
    );
  }

  return (
    <Section title={t('settlement.counterpartyTab.title')} actions={link} data-testid='counterparty-settlement'>
      <div className='flex flex-col gap-3'>{body}</div>
    </Section>
  );
}
