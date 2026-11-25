import { Link, type LinkProps } from '@tanstack/react-router';
import type { LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { BuyerTier, KybRisk } from '@/api/finance';
import { buyerTierLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

const NBSP = '\u00a0';

/** Commission rate `5` → `5,0 %` (Figma always shows one decimal). */
export const formatRate = (rate: number) => `${formatNumber(rate, { minimumFractionDigits: 1, maximumFractionDigits: 1 })}${NBSP}%`;

/** SCR-722 Firma — szczegóły (84 SCR-606.03 / SCR-607.01, "via Prototype"); owned by the platform batch. */
export const companyProfileHref = (companyId: string) => `/admin/companies/${encodeURIComponent(companyId)}`;

/** `2 godz. 48 min` (85 §2 short units). */
export function useDuration() {
  const { t } = useTranslation();
  return React.useCallback(
    (ms: number) => {
      const minutes = Math.max(0, Math.round(Math.abs(ms) / 60000));
      return t('admin.platform.duration', { hours: Math.floor(minutes / 60), minutes: minutes % 60 });
    },
    [t]
  );
}

/** Buyer credit tier A–D (TierBadge scale=buyer; vault 81 §3.1: A/B good, C mid, D bad). */
export function BuyerTierBadge({ tier, short, className }: { tier: BuyerTier; short?: boolean; className?: string }) {
  const { t } = useTranslation();
  return (
    <TierBadge
      scale='buyer'
      level={buyerTierLevel(tier)}
      label={short ? tier : t('finance.tier.buyer', { tier })}
      aria-label={t('finance.tier.buyer', { tier })}
      className={className}
    />
  );
}

/** KYB risk LOW / MEDIUM / HIGH as a TierBadge (scale=kyb). */
export function KybRiskBadge({ risk }: { risk: KybRisk }) {
  const { t } = useTranslation();
  const level = risk === 'LOW' ? 'Good' : risk === 'MEDIUM' ? 'Mid' : 'Bad';
  return <TierBadge scale='kyb' level={level} label={t(`finance.kyb.${risk}`)} />;
}

export interface IconListItemProps {
  icon: LucideIcon;
  title: React.ReactNode;
  description?: React.ReactNode;
  trailing?: React.ReactNode;
  /** Router link target — renders the whole row as a link. */
  link?: LinkProps;
}

/** Card list row: 32 px muted icon tile, title, caption, optional trailing chip (Na skróty, Historia zmian, Reguły). */
export function IconListItem({ icon: Icon, title, description, trailing, link }: IconListItemProps) {
  const body = (
    <>
      <span aria-hidden className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
        <Icon className='size-4' />
      </span>
      <span className='flex min-w-0 flex-1 flex-col'>
        <span className='type-body-strong text-foreground'>{title}</span>
        {description ? <span className='type-caption text-muted-foreground'>{description}</span> : null}
      </span>
      {trailing}
    </>
  );
  const className = 'flex items-center gap-3 py-3';
  return (
    <li className='border-b border-border last:border-b-0'>
      {link ? (
        <Link {...link} className={cn(className, '-mx-2 rounded-md px-2 outline-none hover:bg-muted/60 focus-visible:ring-2 focus-visible:ring-ring')}>
          {body}
        </Link>
      ) : (
        <div className={className}>{body}</div>
      )}
    </li>
  );
}

export function IconList({ children, label }: { children: React.ReactNode; label?: string }) {
  return (
    <ul aria-label={label} className='flex flex-col'>
      {children}
    </ul>
  );
}
