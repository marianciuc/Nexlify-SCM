import { Ban, MailQuestion } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { isKybCaseOpen, kybScore, type KybCase } from '@/api/platform';
import { RiskFactorList } from '@/components/domain/platform/RiskFactorList';
import { StatusChip, type StatusChipSize } from '@/components/status/StatusChip';
import { kybLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';

/**
 * Case status: the `kyb` machine (81 §3) plus two case-level states of the queue — an open case with a
 * blocking registry flag ("Wynik blokujący", 37 §5) and a pending document request ("Uzupełnienie", DLG-711).
 */
export function KybCaseStatusChip({ kybCase, size }: { kybCase: KybCase; size?: StatusChipSize }) {
  const { t } = useTranslation();
  if (kybCase.blockingFlag && isKybCaseOpen(kybCase)) {
    return <StatusChip tone='danger' icon={Ban} size={size} label={t('admin.verification.status.blockingFlag')} />;
  }
  if (kybCase.status === 'NEEDS_INFO') {
    return <StatusChip tone='info' icon={MailQuestion} size={size} label={t('admin.verification.status.NEEDS_INFO')} />;
  }
  return <StatusChip machine='kyb' status={kybCase.status} size={size} />;
}

/** KYB risk tier (TierBadge scale kyb). `withScore` adds "· 12 pkt" and the factor list in the ⓘ popover. */
export function KybTierBadge({ kybCase, withScore = false }: { kybCase: KybCase; withScore?: boolean }) {
  const { t } = useTranslation();
  const score = kybScore(kybCase);
  const level = kybLevel(score);
  return (
    <TierBadge
      scale='kyb'
      level={level}
      label={withScore ? t('admin.verification.detail.tierChip', { tier: t(`tier.kyb.${level}`), score }) : undefined}
      explanation={
        withScore ? (
          <RiskFactorList
            type='KYB'
            score={score}
            factors={kybCase.riskFactors}
            title={t('admin.verification.detail.risk.listTitle')}
            className='max-w-none border-0'
          />
        ) : undefined
      }
    />
  );
}
