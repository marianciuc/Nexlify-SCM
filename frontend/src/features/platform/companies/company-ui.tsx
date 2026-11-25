import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';

import { companyKybCode } from '@/api/platform/companies-queries';
import type { PlatformCompany } from '@/api/platform/companies-types';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { EMPTY_VALUE, formatDayMonth } from '@/lib/format';

/**
 * KYB chip of a company (SCR-721 column "KYB": Zweryfikowana / Reweryfikacja / Zablokowana). In the SCR-722
 * header (`withDue`) the re-verification chip carries its date: "Reweryfikacja do 30.11".
 */
export function CompanyKybChip({ company, size = 'sm', withDue = false }: { company: PlatformCompany; size?: StatusChipSize; withDue?: boolean }) {
  const { t } = useTranslation();
  const code = companyKybCode(company);
  const label =
    withDue && code === 'REVERIFICATION_DUE' && company.reverifyAt
      ? t('admin.companies.kyb.reverificationDue', { date: formatDayMonth(company.reverifyAt) })
      : companyKybLabel(t, code);
  return <StatusChip machine='kyb' status={code} size={size} label={label} />;
}

/** KYB label of the SCR-721 list: the `kyb` registry label, shortened to "Reweryfikacja" in the table (Figma). */
export function companyKybLabel(t: TFunction, code: ReturnType<typeof companyKybCode>): string {
  return code === 'REVERIFICATION_DUE' ? t('admin.companies.kyb.REVERIFICATION_DUE') : t(`status.kyb.${code}`);
}

/** "A · S_s 94" / "D · —" (SCR-721 column "Tier · S_s"). */
export function tierScoreText(c: Pick<PlatformCompany, 'buyerTier' | 'sellerScore'>) {
  return `${c.buyerTier ?? EMPTY_VALUE} · ${c.sellerScore === null ? EMPTY_VALUE : `S_s ${c.sellerScore}`}`;
}

export const capabilitiesText = (c: Pick<PlatformCompany, 'capabilities'>) => c.capabilities.join(' · ');
