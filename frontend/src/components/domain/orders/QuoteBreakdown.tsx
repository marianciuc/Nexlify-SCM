import { TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Money } from '@/components/money/Money';
import { cn } from '@/lib/utils';

/** Figma `QuoteBreakdown` (18:2762) `Mode`. `Fallback` = no carrier price list, estimated rate ("≈"). */
export type QuoteBreakdownMode = 'Normal' | 'Fallback';

export interface QuoteLine {
  label: React.ReactNode;
  /** Net amount, API decimal string. */
  amount: string;
}

export interface QuoteBreakdownProps extends Omit<React.ComponentProps<'section'>, 'children' | 'title'> {
  mode?: QuoteBreakdownMode;
  title?: React.ReactNode;
  lines: ReadonlyArray<QuoteLine>;
  /** Net total, API decimal string. */
  total: string;
  /** Overrides the Fallback warning text. */
  fallbackMessage?: React.ReactNode;
}

/** Delivery quote breakdown (DLG-102): components + net total. */
export function QuoteBreakdown({ mode = 'Normal', title, lines, total, fallbackMessage, className, ...props }: QuoteBreakdownProps) {
  const { t } = useTranslation();
  const titleId = React.useId();
  const fallback = mode === 'Fallback';
  return (
    <section
      data-slot='quote-breakdown'
      data-mode={mode}
      aria-labelledby={titleId}
      className={cn('flex w-full max-w-[360px] flex-col gap-2 rounded-lg border border-border bg-card p-4', className)}
      {...props}
    >
      <h3 id={titleId} className='type-heading-3 text-foreground'>
        {title ?? t('domain.quote.title')}
      </h3>
      {fallback ? (
        <p className='flex items-center gap-1.5 rounded-md bg-status-warning-bg px-2 py-1.5 type-caption text-status-warning-fg'>
          <TriangleAlert aria-hidden='true' className='size-3.5 shrink-0' />
          {fallbackMessage ?? t('domain.quote.fallback')}
        </p>
      ) : null}
      <dl className='flex flex-col gap-2'>
        {lines.map((line, i) => (
          <div key={i} className='flex items-start gap-2 type-body'>
            <dt className='flex-1 text-muted-foreground'>{line.label}</dt>
            <dd className='text-foreground'>
              <Money amount={line.amount} showBasis={false} layout='inline' size='inherit' />
            </dd>
          </div>
        ))}
        <div className='flex items-start gap-2 border-t border-border pt-2 type-body-strong text-foreground'>
          <dt className='flex-1'>{t('domain.quote.totalNet')}</dt>
          <dd className='inline-flex items-baseline gap-1'>
            {fallback ? (
              <span aria-label={t('domain.quote.approx')} title={t('domain.quote.approx')}>
                ≈
              </span>
            ) : null}
            <Money amount={total} showBasis={false} layout='inline' size='inherit' />
          </dd>
        </div>
      </dl>
    </section>
  );
}

QuoteBreakdown.displayName = 'QuoteBreakdown';
