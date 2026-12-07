import { createFileRoute, redirect } from '@tanstack/react-router';

/** The group has no page of its own: the breadcrumb "Sprzedaż i zakupy" leads to the counterparties list. */
export const Route = createFileRoute('/supplier/inventory/trade/')({
  beforeLoad: () => {
    throw redirect({ to: '/supplier/inventory/trade/counterparties', replace: true });
  },
});
