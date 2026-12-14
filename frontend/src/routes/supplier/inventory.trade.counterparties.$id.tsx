import { createFileRoute } from '@tanstack/react-router';

import { CounterpartyCardScreen } from '@/features/trade/counterparties/CounterpartyCardScreen';

/** SCR-T03 Kontrahent — karta (`?edit=1` opens the edit form). */
export const Route = createFileRoute('/supplier/inventory/trade/counterparties/$id')({
  validateSearch: (search: Record<string, unknown>): { edit?: boolean } => ({
    edit: search.edit === true || search.edit === 'true' || search.edit === 1 || search.edit === '1' ? true : undefined,
  }),
  component: CounterpartyRoute,
});

function CounterpartyRoute() {
  const { id } = Route.useParams();
  const { edit } = Route.useSearch();
  return <CounterpartyCardScreen counterpartyId={id} edit={edit} />;
}
