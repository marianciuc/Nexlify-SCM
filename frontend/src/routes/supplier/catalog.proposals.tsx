import { createFileRoute } from '@tanstack/react-router';

import { ProposalsScreen } from '@/features/supplier/catalog/ProposalsScreen';

type ProposalsSearch = { sent?: string };

/** SCR-212 Zgłoszenia produktów (SAL, OWN); `?sent=<id>` shows the "Wysłano zgłoszenie" alert after SCR-211. */
export const Route = createFileRoute('/supplier/catalog/proposals')({
  validateSearch: (search: Record<string, unknown>): ProposalsSearch => (typeof search.sent === 'string' ? { sent: search.sent } : {}),
  component: ProposalsRoute,
  staticData: { crumb: { label: 'supplier.sales.crumbs.proposals' } },
});

function ProposalsRoute() {
  const { sent } = Route.useSearch();
  return <ProposalsScreen sent={sent} />;
}
