import { createFileRoute } from '@tanstack/react-router';

import { InvoicingSettingsScreen } from '@/features/company/invoicing/InvoicingSettingsScreen';

/** SCR-814 Fakturowanie i KSeF (OWN edits all; CFN edits the invoice settings and reads KSeF). */
export const Route = createFileRoute('/company/invoicing')({
  component: RouteComponent,
});

function RouteComponent() {
  return <InvoicingSettingsScreen />;
}
