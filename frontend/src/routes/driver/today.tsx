import { createFileRoute } from '@tanstack/react-router';

import { TodayScreen } from '@/features/driver/today/TodayScreen';

/** SCR-501 Mój kurs dziś (+ DLG-501 via ?dialog=DLG-501). */
export const Route = createFileRoute('/driver/today')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: TodayScreen,
  staticData: { crumb: { label: 'today' } },
});
