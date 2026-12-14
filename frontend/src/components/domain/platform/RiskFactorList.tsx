import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { buyerTier, buyerTierLevel, kybLevel } from '@/components/status/tier-levels';
import type { TierLevel } from '@/components/status/TierBadge';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `RiskFactorList` (22:3106) `Type`. */
export type RiskFactorListType = 'Buyer' | 'KYB';

export interface RiskFactor {
  label: React.ReactNode;
  /** Contribution to the score in points (`+18`, `-6`, `0`). */
  points: number;
}

/** Factor tone: ≤ 0 lowers the risk (success), < 15 moderate (warning), ≥ 15 strong (danger). */
export function riskFactorTone(points: number): 'success' | 'warning' | 'danger' {
  if (points <= 0) return 'success';
  return points >= 15 ? 'danger' : 'warning';
}

const BAR = { success: 'bg-status-success-fg', warning: 'bg-status-warning-fg', danger: 'bg-status-danger-fg' } as const;
const TEXT = { success: 'text-status-success-fg', warning: 'text-status-warning-fg', danger: 'text-status-danger-fg' } as const;
const LEVEL_TEXT: Record<TierLevel, string> = { Good: TEXT.success, Mid: TEXT.warning, Bad: TEXT.danger };

const signed = (points: number) => (points > 0 ? `+${formatNumber(points)}` : formatNumber(points));

export interface RiskFactorListProps extends Omit<React.ComponentProps<'section'>, 'children' | 'title'> {
  type: RiskFactorListType;
  /** Total score 0–100. */
  score: number;
  factors: ReadonlyArray<RiskFactor>;
  title?: React.ReactNode;
}

/**
 * Risk score factors with point contributions (SCR-606, SCR-712): colour + sign + value. Explainability of the
 * decision (AI Act / GDPR art. 22). Also used as the TierBadge ⓘ popover content.
 */
export function RiskFactorList({ type, score, factors, title, className, ...props }: RiskFactorListProps) {
  const { t } = useTranslation();
  const titleId = React.useId();
  const level = type === 'KYB' ? kybLevel(score) : buyerTierLevel(buyerTier(score));
  return (
    <section
      data-slot='risk-factor-list'
      data-type={type}
      aria-labelledby={titleId}
      className={cn('w-full max-w-[400px] overflow-hidden rounded-lg border border-border bg-card', className)}
      {...props}
    >
      <div className='flex items-center gap-2 border-b border-border px-4 py-3'>
        <h3 id={titleId} className='flex-1 type-body-strong text-foreground'>
          {title ?? t(`domain.risk.title.${type}`)}
        </h3>
        <span className={cn('type-mono-strong tabular-nums', LEVEL_TEXT[level])}>
          <span aria-hidden='true'>{score} / 100</span>
          <span className='sr-only'>{t('domain.risk.scoreSr', { score })}</span>
        </span>
      </div>
      <ul>
        {factors.map((f, i) => {
          const tone = riskFactorTone(f.points);
          return (
            <li key={i} className={cn('flex items-center gap-2.5 px-4 py-2.5', i < factors.length - 1 && 'border-b border-border')}>
              <span aria-hidden='true' className={cn('h-5 w-1 shrink-0 rounded-full', BAR[tone])} />
              <span className='flex-1 type-body text-foreground'>{f.label}</span>
              <span className={cn('type-mono-strong tabular-nums', TEXT[tone])}>
                {signed(f.points)}
                <span className='sr-only'> {t('domain.risk.points')}</span>
              </span>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

RiskFactorList.displayName = 'RiskFactorList';
