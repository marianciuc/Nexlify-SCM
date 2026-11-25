import { createFileRoute } from '@tanstack/react-router';

import { RequestsListScreen } from '@/features/buyer/rfq/RequestsListScreen';

/** SCR-113 Zapytania ofertowe (BUY, OWN). `?scenario=empty` shows the empty state in fixture mode. */
export const Route = createFileRoute('/buyer/requests/')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string } => (typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
  component: RequestsListScreen,
});
