import { Link } from '@tanstack/react-router';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { ExceptionRow, ExceptionType } from '@/api/billing/settlements-types';
import { TRADE_PATHS } from '@/features/trade/TradeAccess';
import { formatDate, formatMoney } from '@/lib/format';

import { FINANCE_PATHS } from '../finance-paths';

/** The order of the groups: the order of the server's queries. */
const ORDER: ExceptionType[] = ['ADVANCE_WITHOUT_PAYMENT', 'TO_REFUND', 'UNALLOCATED_PAYMENT', 'ACKNOWLEDGED_WARNING'];

/**
 * Where the document of an exception lives. An advance invoice is a sales invoice, a payment is a payment; the "to refund"
 * document may be a sales or a supplier invoice and the row does not say which, so it has no link (the counterparty card lists it).
 */
export function exceptionPath(row: ExceptionRow): string | null {
  switch (row.type) {
    case 'ADVANCE_WITHOUT_PAYMENT':
      return TRADE_PATHS.invoice(row.documentId);
    case 'UNALLOCATED_PAYMENT':
    case 'ACKNOWLEDGED_WARNING':
      return FINANCE_PATHS.payment(row.documentId);
    default:
      return null;
  }
}

/** The matters to clear up, one group per kind with its own explanation: advances without a payment, amounts to refund, unallocated payments, acknowledged warnings. */
export function ExceptionsList({ rows, truncated = false }: { rows: ExceptionRow[]; truncated?: boolean }) {
  const { t } = useTranslation();
  const idPrefix = React.useId();
  const groups = ORDER.map(type => ({ type, rows: rows.filter(r => r.type === type) })).filter(g => g.rows.length > 0);
  return (
    <div className='flex min-w-0 flex-col gap-5'>
      {groups.map(group => {
        const headingId = `${idPrefix}-${group.type}`;
        return (
          <div key={group.type} role='group' aria-labelledby={headingId} className='overflow-hidden rounded-lg border border-border bg-card'>
            <div className='border-b border-border px-4 py-3'>
              <h2 id={headingId} className='type-heading-3'>
                {truncated ? t(`settlement.exception.${group.type}`) : t('settlement.settlements.exceptions.group', { label: t(`settlement.exception.${group.type}`), count: group.rows.length })}
              </h2>
              <p className='type-caption text-muted-foreground'>{t(`settlement.settlements.exceptions.hint.${group.type}`)}</p>
            </div>
            <ul className='divide-y divide-border'>
              {group.rows.map(row => {
                const path = exceptionPath(row);
                return (
                  <li key={`${row.type}:${row.documentId}`} className='flex flex-wrap items-baseline gap-x-6 gap-y-1 px-4 py-2.5'>
                    <span className='type-mono w-48'>
                      {path ? (
                        <Link to={path} className='text-primary hover:underline'>
                          {row.documentNumber}
                        </Link>
                      ) : (
                        row.documentNumber
                      )}
                    </span>
                    <span className='min-w-0 flex-1'>
                      {row.counterpartyId ? (
                        <Link to={FINANCE_PATHS.counterparty(row.counterpartyId)} className='text-primary hover:underline'>
                          {row.counterpartyName}
                        </Link>
                      ) : (
                        <span className='text-muted-foreground'>{row.counterpartyName ?? t('settlement.settlements.exceptions.noCounterparty')}</span>
                      )}
                    </span>
                    <span className='type-caption w-24 text-muted-foreground'>{formatDate(row.date)}</span>
                    <span className='w-28 text-right tabular-nums'>{formatMoney(row.amount)}</span>
                  </li>
                );
              })}
            </ul>
          </div>
        );
      })}
    </div>
  );
}
