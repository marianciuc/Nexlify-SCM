import { createFileRoute } from '@tanstack/react-router';

import { CashRegistersScreen } from '@/features/settlements/cash/CashRegistersScreen';

/** SCR-F01 Kasa — the cash registers of the company. */
export const Route = createFileRoute('/supplier/inventory/finance/cash/')({
  component: CashRegistersScreen,
});
