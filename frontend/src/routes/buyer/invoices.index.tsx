import { createFileRoute } from '@tanstack/react-router';

import { InvoicesListScreen } from '@/features/buyer/invoices/InvoicesListScreen';

/** SCR-109 Faktury (BUY, OWN, CFN). `?scenario=empty` shows E1; DLG-108 via `?dialog=DLG-108`. */
export const Route = createFileRoute('/buyer/invoices/')({
  validateSearch: (search: Record<string, unknown>): { scenario?: string; dialog?: string } => ({
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
  }),
  component: InvoicesListScreen,
});
