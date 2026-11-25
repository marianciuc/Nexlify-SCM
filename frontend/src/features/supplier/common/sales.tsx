/**
 * Building blocks shared by the Sprzedaż screens of batch W3-seller (orders, pricing, reports).
 * Candidates for promotion to `src/components/` in phase 5.
 */
import { Link, useRouterState } from '@tanstack/react-router';
import type { TFunction } from 'i18next';
import {
  BadgeCheck,
  CircleCheck,
  CircleX,
  Inbox,
  PackageCheck,
  PackageOpen,
  ShieldAlert,
  TrendingDown,
  TrendingUp,
  Truck,
  TriangleAlert,
  type LucideIcon,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { MIN_MARGIN_PCT, WARN_MARGIN_PCT } from '@/api/catalog/seller-pricing-math';
import { isScenario } from '@/api/fixture-scenario';
import { isApiError } from '@/api/http';
import type { SalesStage } from '@/api/orders/sales-types';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { useCan, useAccessSubject, can } from '@/lib/access';
import { formatNumber, intlLocale, TIME_ZONE } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Seller-side stage → chip (SCR-213: Nowe, Do kompletacji, Gotowe do odbioru, W drodze, Wstrzymane (ryzyko) …). */
const STAGE_CHIP: Record<SalesStage, { tone: StatusTone; icon: LucideIcon }> = {
  risk: { tone: 'danger', icon: ShieldAlert },
  new: { tone: 'warning', icon: Inbox },
  toPick: { tone: 'info', icon: PackageOpen },
  ready: { tone: 'success', icon: PackageCheck },
  shipped: { tone: 'progress', icon: Truck },
  delivered: { tone: 'success', icon: CircleCheck },
  completed: { tone: 'muted', icon: BadgeCheck },
  disputed: { tone: 'danger', icon: TriangleAlert },
  cancelled: { tone: 'muted', icon: CircleX },
};

export function SalesStageChip({ stage, size }: { stage: SalesStage; size?: 'sm' | 'md' }) {
  const { t } = useTranslation();
  const chip = STAGE_CHIP[stage];
  return <StatusChip tone={chip.tone} icon={chip.icon} size={size} label={t(`supplier.sales.stage.${stage}`)} />;
}

/** Margin as a traffic-light chip (≥ 10 % green, 5–10 % amber, < 5 % red) — same rule as SCR-202. */
export function MarginChip({ value }: { value: number }) {
  const label = `${formatNumber(value, { minimumFractionDigits: 1, maximumFractionDigits: 1 })}\u00a0%`;
  if (value >= WARN_MARGIN_PCT) return <StatusChip tone='success' icon={TrendingUp} label={label} />;
  if (value >= MIN_MARGIN_PCT) return <StatusChip tone='warning' icon={TrendingDown} label={label} />;
  return <StatusChip tone='danger' icon={TriangleAlert} label={label} />;
}

/** `15,1 %` */
export const pct = (value: number, digits = 1) =>
  `${formatNumber(value, { minimumFractionDigits: digits, maximumFractionDigits: digits })}\u00a0%`;

/**
 * 💰 visibility (vault 82): margin, cost and profit are shown to roles with `profit.view`.
 * `?scenario=noFinance` previews the S frame of a role without it.
 */
export function useCanSeeMoney(): boolean {
  return useCan('profit.view') && !isScenario('noFinance');
}

/** Icon tile + title + caption + trailing chip — list rows in cards (Niski stan, Dokumenty, Historia zmian). */
export function IconListItem({
  icon: Icon,
  title,
  caption,
  trailing,
  href,
  className,
}: {
  icon: LucideIcon;
  title: React.ReactNode;
  caption?: React.ReactNode;
  trailing?: React.ReactNode;
  href?: string;
  className?: string;
}) {
  const body = (
    <>
      <span aria-hidden className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
        <Icon className='size-4' />
      </span>
      <span className='flex min-w-0 flex-1 flex-col'>
        <span className='type-body-strong truncate text-foreground'>{title}</span>
        {caption ? <span className='type-caption truncate text-muted-foreground'>{caption}</span> : null}
      </span>
      {trailing ? <span className='shrink-0'>{trailing}</span> : null}
    </>
  );
  const base = cn('flex min-w-0 items-center gap-3 py-3', className);
  return (
    <li className='border-b border-border last:border-b-0'>
      {href ? (
        <Link to={href} className={cn(base, 'rounded-sm hover:bg-muted/50 focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none')}>
          {body}
        </Link>
      ) : (
        <div className={base}>{body}</div>
      )}
    </li>
  );
}

export function IconList({ label, children, className }: { label: string; children: React.ReactNode; className?: string }) {
  return (
    <ul aria-label={label} className={cn('flex flex-col', className)}>
      {children}
    </ul>
  );
}

const REPORTS = [
  { id: 'profit', href: '/supplier/profit' },
  { id: 'score', href: '/supplier/scorecard' },
  { id: 'abc', href: '/supplier/inventory/abc-xyz' },
  { id: 'forecast', href: '/supplier/inventory/forecast' },
  { id: 'finance', href: '/supplier/finance' },
] as const;

/**
 * Line tabs between the seller reports (menu "Raporty" opens SCR-222). Not in the Figma frames — the sidebar has one
 * "Raporty" item, so the other report screens need an entry point. Items the role cannot open are hidden.
 */
export function ReportsNav() {
  const { t } = useTranslation();
  const subject = useAccessSubject();
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const items = REPORTS.filter((r) => can(subject, `route:${r.href}`));
  return (
    <nav aria-label={t('supplier.sales.reports.label')} className='-mt-2 flex gap-1 overflow-x-auto border-b border-border'>
      {items.map((item) => {
        const active = pathname.replace(/\/$/, '') === item.href || pathname.startsWith(`${item.href}/`);
        return (
          <Link
            key={item.id}
            to={item.href}
            aria-current={active ? 'page' : undefined}
            className={cn(
              '-mb-px shrink-0 border-b-2 px-2 py-2 type-body whitespace-nowrap focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none',
              active ? 'border-primary font-medium text-foreground' : 'border-transparent text-muted-foreground hover:text-foreground',
            )}
          >
            {t(`supplier.sales.reports.${item.id}`)}
          </Link>
        );
      })}
    </nav>
  );
}

export interface SellerErrorCopy {
  code: string;
  title: string;
  description: string;
}

/**
 * Title + text of an API error for the seller dialogs: `supplier.sales.apiErrors.<CODE>.{title,text}` when the code
 * has copy (vault 85 §5), otherwise the generic text with the correlation id.
 */
export function sellerErrorCopy(t: TFunction, error: unknown, params: Record<string, unknown> = {}): SellerErrorCopy {
  const code = isApiError(error) ? error.code : 'UNKNOWN';
  const key = `supplier.sales.apiErrors.${code}`;
  if (isApiError(error) && t(`${key}.title`, { defaultValue: '' })) {
    return { code, title: t(`${key}.title`, params), description: t(`${key}.text`, params) };
  }
  const correlationId = isApiError(error) ? error.correlationId : undefined;
  return { code, title: t('supplier.sales.apiErrors.generic.title'), description: t('supplier.sales.apiErrors.generic.text', { id: correlationId ?? '—' }) };
}

/** `2026-11` → `lis` (chart axis). */
export function formatMonthShort(id: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { month: 'short', timeZone: TIME_ZONE }).format(new Date(`${id}-15T12:00:00Z`)).replace(/\.$/, '');
}

/** Compact chart axis: `100 k`. */
export const compactAxis = (value: number) => (Math.abs(value) >= 1000 ? `${formatNumber(Math.round(value / 1000))}\u00a0k` : formatNumber(value));
