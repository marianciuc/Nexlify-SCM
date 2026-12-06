import { Link } from '@tanstack/react-router';
import { Ban, Clock, ShieldAlert, TriangleAlert, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { CompanyVerificationStatus } from '@/api/account';
import { useSubscription } from '@/api/company';
import { Alert, AlertAction, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { buttonVariants } from '@/components/ui/button-variants';
import { daysUntil, formatDate } from '@/lib/format';
import { cn } from '@/lib/utils';

type BannerStatus = 'NOT_VERIFIED' | 'PENDING' | 'REVERIFICATION_DUE' | 'BLOCKED';

const BANNER: Record<BannerStatus, { tone: 'warning' | 'info' | 'danger'; icon: LucideIcon }> = {
  NOT_VERIFIED: { tone: 'warning', icon: TriangleAlert },
  PENDING: { tone: 'info', icon: Clock },
  REVERIFICATION_DUE: { tone: 'warning', icon: ShieldAlert },
  // Figma SCR-009 · Stan S3 draws BLOCKED on the warning strip; the chip elsewhere stays danger (81 §3).
  BLOCKED: { tone: 'warning', icon: Ban },
};

/**
 * The NOT_VERIFIED plate invites to verify for trading ("Zamówienia i oferty odblokujemy po weryfikacji"), so a
 * company without the MARKET module (warehouse only, WS-0: the warehouse works without verification) does not see
 * it. Every other status (PENDING, REVERIFICATION_DUE, BLOCKED, …) is shown regardless of MARKET. For NOT_VERIFIED
 * the plate is hidden while the subscription is loading (no flash) and shown when it cannot be read.
 */
export function useCompanyBannerVisible(status: CompanyVerificationStatus | null | undefined): boolean {
  const subscription = useSubscription();
  if (status !== 'NOT_VERIFIED') return true;
  if (subscription.isError) return true;
  return subscription.data?.modules.includes('MARKET') ?? false;
}

/** REVERIFICATION_DUE is announced 14 days ahead (82 SCR-009: "za 14/7/1 dzień"). */
export const REVERIFICATION_WARNING_DAYS = 14;

export interface CompanyStatusBannerProps {
  status: CompanyVerificationStatus;
  reverificationDueAt?: string | null;
  /** "Dokończ weryfikację" / "Weryfikacja firmy" target (SCR-803) — omitted when the user cannot open it. */
  verificationHref?: string | null;
  /** Reference time (tests). */
  now?: Date;
  className?: string;
}

/**
 * Company status plate under the topbar (full border + status tint, no side stripe) (SCR-009 S1–S3, vault 85 §6 "co + co zrobić"). Renders nothing
 * for VERIFIED / REJECTED and for a re-verification deadline further than 14 days away.
 */
export function CompanyStatusBanner({ status, reverificationDueAt, verificationHref, now = new Date(), className }: CompanyStatusBannerProps) {
  const { t } = useTranslation();
  if (!(status in BANNER)) return null;
  const key = status as BannerStatus;
  let days = 0;
  if (key === 'REVERIFICATION_DUE') {
    if (!reverificationDueAt) return null;
    days = Math.max(0, daysUntil(reverificationDueAt, now));
    if (days > REVERIFICATION_WARNING_DAYS) return null;
  }
  const { tone, icon: Icon } = BANNER[key];
  const values = { count: days, date: reverificationDueAt ? formatDate(reverificationDueAt) : '' };
  const action = key === 'NOT_VERIFIED' || key === 'REVERIFICATION_DUE' ? verificationHref : null;

  return (
    <Alert tone={tone} layout='banner' data-company-status={key} className={cn('shrink-0 rounded-lg border px-4 sm:px-4', className)}>
      <Icon aria-hidden />
      <AlertTitle className='line-clamp-none'>{t(`shell.companyBanner.${key}.title`, values)}</AlertTitle>
      <AlertDescription>{t(`shell.companyBanner.${key}.text`, values)}</AlertDescription>
      {action ? (
        <AlertAction>
          <Link to={action} className={buttonVariants({ variant: 'outline', size: 'sm' })}>
            {t(`shell.companyBanner.${key}.action`)}
          </Link>
        </AlertAction>
      ) : null}
    </Alert>
  );
}
CompanyStatusBanner.displayName = 'CompanyStatusBanner';
