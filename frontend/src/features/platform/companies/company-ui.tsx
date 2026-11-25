import { CircleCheck, CircleX, Hourglass, Lock, RefreshCw, ShieldQuestion, type LucideIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { companyKybCode } from '@/api/platform/companies-queries';
import type { PlatformCompany } from '@/api/platform/companies-types';
import type { StatusTone } from '@/components/status/status-meta';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatDate } from '@/lib/format';

const KYB_CHIP: Record<ReturnType<typeof companyKybCode>, [StatusTone, LucideIcon]> = {
  VERIFIED: ['success', CircleCheck],
  REVERIFICATION_DUE: ['warning', RefreshCw],
  BLOCKED: ['danger', Lock],
  PENDING: ['warning', Hourglass],
  REJECTED: ['danger', CircleX],
  NOT_VERIFIED: ['neutral', ShieldQuestion],
};

/**
 * KYB chip of a company (SCR-721 column "KYB": Zweryfikowana / Reweryfikacja / Zablokowana). In the SCR-722
 * header (`withDue`) the re-verification chip carries its date: "Reweryfikacja do 30.11".
 */
export function CompanyKybChip({ company, size = 'sm', withDue = false }: { company: PlatformCompany; size?: StatusChipSize; withDue?: boolean }) {
  const { t } = useTranslation();
  const code = companyKybCode(company);
  const [tone, icon] = KYB_CHIP[code];
  const label =
    withDue && code === 'REVERIFICATION_DUE' && company.reverifyAt
      ? t('admin.companies.kyb.reverificationDue', { date: formatDate(company.reverifyAt).slice(0, 5) })
      : t(`admin.companies.kyb.${code}`);
  return <StatusChip tone={tone} icon={icon} size={size} label={label} />;
}

/** "A · S_s 94" / "D · —" (SCR-721 column "Tier · S_s"). */
export function tierScoreText(c: Pick<PlatformCompany, 'buyerTier' | 'sellerScore'>) {
  return `${c.buyerTier ?? EMPTY_VALUE} · ${c.sellerScore === null ? EMPTY_VALUE : `S_s ${c.sellerScore}`}`;
}

export const capabilitiesText = (c: Pick<PlatformCompany, 'capabilities'>) => c.capabilities.join(' · ');
