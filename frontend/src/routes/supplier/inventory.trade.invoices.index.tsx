import { createFileRoute } from '@tanstack/react-router';

import { InvoicesScreen } from '@/features/trade/invoices/InvoicesScreen';

/** SCR-T11 Faktury. */
export const Route = createFileRoute('/supplier/inventory/trade/invoices/')({
  component: InvoicesScreen,
});
