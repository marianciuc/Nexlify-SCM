import { createFileRoute } from '@tanstack/react-router';

import { DisputesListScreen } from '@/features/buyer/disputes/DisputesListScreen';

/** SCR-122 Spory (BUY, OWN). `?scenario=empty` shows E1 in fixture mode. */
export const Route = createFileRoute('/buyer/claims/')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: DisputesListScreen,
});
