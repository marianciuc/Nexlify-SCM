import { createFileRoute } from '@tanstack/react-router';

import { SellerDashboardScreen } from '@/features/supplier/dashboard/SellerDashboardScreen';

/** SCR-201 Pulpit sprzedaży (SAL, OWN, CFN). S frames: `?scenario=noFinance` (S1), `?scenario=new` (S2). */
export const Route = createFileRoute('/supplier/dashboard')({
  component: SellerDashboardScreen,
});
