/**
 * Building blocks shared by the Sprzedaż screens of batch W3-seller (orders, pricing, reports).
 * Candidates for promotion to `src/components/` in phase 5.
 */
import { Link, useRouterState } from '@tanstack/react-router';
import type { TFunction } from 'i18next';
import { TrendingDown, TrendingUp, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { MIN_MARGIN_PCT, WARN_MARGIN_PCT } from '@/api/catalog/seller-pricing-math';
import { isScenario } from '@/api/fixture-scenario';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { StatusChip } from '@/components/status/StatusChip';
import { useCan, useAccessSubject, can } from '@/lib/access';
import { apiErrorCopy } from '@/lib/api-error-copy';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';
import { ANALYSIS_ROUTES } from '@/workspaces/analysis-menu';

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

const REPORTS = [
  { id: 'profit', href: '/supplier/profit' },
  { id: 'score', href: '/supplier/scorecard' },
  { id: 'abc', href: '/supplier/inventory/abc-xyz' },
  { id: 'forecast', href: ANALYSIS_ROUTES.replenishment },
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
export function sellerErrorCopy(t: TFunction, error: unknown, params: Record<string, unknown> = {}): SellerErrorCopy | null {
  // a 402 plan restriction is answered by the global upgrade dialog, no second banner in the form
  if (isPlanRestriction(error)) return null;
  const { code, title, description } = apiErrorCopy(t, error, {
    scope: 'supplier.sales.apiErrors',
    textKey: 'text',
    params,
    generic: { title: 'supplier.sales.apiErrors.generic.title', description: 'supplier.sales.apiErrors.generic.text' },
  });
  return { code, title, description };
}

