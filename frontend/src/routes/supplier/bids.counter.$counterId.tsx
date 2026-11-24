import { createFileRoute } from '@tanstack/react-router';

import { CounterResponseScreen } from '@/features/supplier/bids/CounterResponseScreen';

/** SCR-221 Odpowiedź na kontrpropozycję (SAL, OWN). */
export const Route = createFileRoute('/supplier/bids/counter/$counterId')({
  component: CounterRoute,
  staticData: { crumb: { label: 'supplier.sales.crumbs.counter' } },
});

function CounterRoute() {
  const { counterId } = Route.useParams();
  return <CounterResponseScreen key={counterId} counterId={counterId} />;
}
