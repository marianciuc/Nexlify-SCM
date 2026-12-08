import { createFileRoute } from '@tanstack/react-router';

import { PurchaseInvoiceScreen } from '@/features/settlements/purchase/PurchaseInvoiceScreen';

/** SCR-F08 Faktura zakupu — karta. Addressed by id: the number contains slashes. */
export const Route = createFileRoute('/supplier/inventory/finance/purchase-invoices/$id')({
  component: PurchaseInvoiceRoute,
});

function PurchaseInvoiceRoute() {
  const { id } = Route.useParams();
  return <PurchaseInvoiceScreen invoiceId={id} />;
}
