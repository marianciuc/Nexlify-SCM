import { useTranslation } from 'react-i18next';

import { Notice } from '@/components/feedback/Notice';

/** Shown in a dialog whose last attempt has an unknown outcome: the fields are locked, only "try again" and close remain. */
export function OutcomeUnknownNote() {
  const { t } = useTranslation();
  return (
    <Notice tone='warning' layout='inline' title={t('trade.invoices.outcomeUnknown.title')} role='status' data-testid='outcome-unknown'>
      {t('trade.invoices.outcomeUnknown.text')}
    </Notice>
  );
}
