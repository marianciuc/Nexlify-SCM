import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { BuyerTier, KybRisk } from '@/api/finance';
import { buyerTierLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';
import { formatNumber } from '@/lib/format';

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

