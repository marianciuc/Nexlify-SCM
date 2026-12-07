import { createFileRoute } from '@tanstack/react-router';

import { CashRegisterScreen } from '@/features/settlements/cash/CashRegisterScreen';

/** SCR-F02 Kasa — documents and cash reports of one register. */
export const Route = createFileRoute('/supplier/inventory/finance/cash/$registerId')({
  component: CashRegisterRoute,
});

function CashRegisterRoute() {
  const { registerId } = Route.useParams();
  return <CashRegisterScreen registerId={registerId} />;
}
