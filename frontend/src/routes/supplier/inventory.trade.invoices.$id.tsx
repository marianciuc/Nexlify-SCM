import { createFileRoute } from '@tanstack/react-router';

import { InvoiceScreen } from '@/features/trade/invoices/InvoiceScreen';

/** SCR-T12 Faktura — karta. The invoice is addressed by id: its number contains slashes. */
export const Route = createFileRoute('/supplier/inventory/trade/invoices/$id')({
  component: InvoiceRoute,
});

function InvoiceRoute() {
  const { id } = Route.useParams();
  return <InvoiceScreen invoiceId={id} />;
}
