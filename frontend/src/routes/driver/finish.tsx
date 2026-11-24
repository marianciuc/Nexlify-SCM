import { createFileRoute } from '@tanstack/react-router';

import { FinishScreen } from '@/features/driver/finish/FinishScreen';

/** SCR-507 Zakończ kurs. */
export const Route = createFileRoute('/driver/finish')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: FinishScreen,
  staticData: { crumb: { label: 'finish' } },
});
