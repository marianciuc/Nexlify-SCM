import { History } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { StateFrame } from '@/patterns/StateFrame';

/** Historia zmian of the partner fleet (spec 5.16). Placeholder until the audit screen of Task 12. */
export function HistoryScreen() {
  const { t } = useTranslation();
  return <StateFrame type='empty' icon={History} title={t('transport.history.title')} description={t('transport.history.soon')} />;
}
