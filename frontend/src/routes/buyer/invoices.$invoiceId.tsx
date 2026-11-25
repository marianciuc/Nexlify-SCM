import { createFileRoute } from '@tanstack/react-router';

import { InvoiceDetailScreen } from '@/features/buyer/invoices/InvoiceDetailScreen';

/**
 * SCR-110 Faktura — szczegóły (BUY, OWN, CFN). Overlays DLG-108 / DLG-109 via `?dialog=`;
 * `?scenario=partial|overdue|corrected|cancelled` = S1–S4 in fixture mode.
 */
export const Route = createFileRoute('/buyer/invoices/$invoiceId')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: InvoiceDetailPage,
  staticData: { crumb: { label: 'buyer.menu.invoices' } },
});

function InvoiceDetailPage() {
  const { invoiceId } = Route.useParams();
  return <InvoiceDetailScreen key={invoiceId} invoiceId={invoiceId} />;
}
