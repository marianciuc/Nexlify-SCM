import { Lock } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { Notice } from '@/components/feedback/Notice';
import { Button } from '@/components/ui/button';

import { openApiUpgrade } from './api-plan';

/** Shown on the integrations screens while the plan has no `API`: keys and the access by API are a Pro feature. */
export function ApiPlanNotice() {
  const { t } = useTranslation();
  return (
    <Notice
      data-testid='api-plan-notice'
      tone='info'
      icon={Lock}
      layout='inline'
      title={t('company.integrations.planGate.title')}
      description={t('company.integrations.planGate.text')}
      action={
        <Button size='sm' onClick={openApiUpgrade}>
          {t('company.integrations.planGate.action')}
        </Button>
      }
    />
  );
}
