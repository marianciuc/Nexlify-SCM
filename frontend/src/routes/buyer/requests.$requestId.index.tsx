import { createFileRoute } from '@tanstack/react-router';

import { RequestDetailScreen } from '@/features/buyer/rfq/RequestDetailScreen';
import { validateRfqSearch } from '@/features/buyer/rfq/shared';

/** SCR-118 Zapytanie — przebieg (BUY, OWN). Overlays DLG-113 / DLG-114 via `?dialog=`. */
export const Route = createFileRoute('/buyer/requests/$requestId/')({
  validateSearch: validateRfqSearch,
  component: RequestDetailRoute,
});

function RequestDetailRoute() {
  const { requestId } = Route.useParams();
  return <RequestDetailScreen key={requestId} requestId={requestId} />;
}
