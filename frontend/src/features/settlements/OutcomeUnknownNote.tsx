import { useTranslation } from 'react-i18next';

import { Notice } from '@/components/feedback/Notice';

/**
 * Shown in a settlement dialog whose last attempt has an unknown outcome (network error, timeout, 5xx): the fields are
 * locked and only "Spróbuj ponownie" (the same request under the same key) and close remain.
 */
export function SettlementOutcomeUnknownNote() {
  const { t } = useTranslation();
  return (
    <Notice tone='warning' layout='inline' title={t('settlement.outcomeUnknown.title')} role='status' data-testid='outcome-unknown'>
      {t('settlement.outcomeUnknown.text')}
    </Notice>
  );
}
