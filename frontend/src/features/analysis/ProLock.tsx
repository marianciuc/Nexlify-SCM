import { Lock } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { ApiError } from '@/api/http';
import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';
import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';

/** The plan feature the forecast needs (Magazyn Pro). */
export const FORECAST_FEATURE = 'FORECAST';

/**
 * The card in place of a Pro block when the plan has no `FORECAST` (plan decision 13): the Pro queries are not sent,
 * so there is no 402 to react to; the button opens the same upgrade dialog a 402 `FEATURE_NOT_IN_PLAN` would.
 */
export function ProLock({ title }: { title?: string }) {
  const { t } = useTranslation();
  const open = () =>
    usePlanUpgradeStore.getState().open(
      new ApiError({ status: 402, code: 'FEATURE_NOT_IN_PLAN', detail: 'Feature not in plan', extra: { feature: FORECAST_FEATURE } }),
    );
  return (
    <Notice
      data-testid='analysis-pro-lock'
      tone='info'
      icon={Lock}
      layout='inline'
      title={title ?? t('analysis.proLock.title')}
      description={t('analysis.proLock.text')}
      action={
        <Button size='sm' onClick={open}>
          {t('analysis.proLock.action')}
        </Button>
      }
    />
  );
}
