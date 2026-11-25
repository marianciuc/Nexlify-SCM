import { createFileRoute } from '@tanstack/react-router';

import { CompareScreen } from '@/features/buyer/rfq/CompareScreen';
import { validateRfqSearch } from '@/features/buyer/rfq/shared';

/** SCR-119 Porównanie ofert (BUY, OWN). Overlays DRW-102 / DRW-103 / DLG-115 via `?dialog=` (+ `seller`). */
export const Route = createFileRoute('/buyer/requests/$requestId/compare')({
  validateSearch: validateRfqSearch,
  component: CompareRoute,
});

function CompareRoute() {
  const { requestId } = Route.useParams();
  const { dialog, seller } = Route.useSearch();
  return <CompareScreen key={requestId} requestId={requestId} dialog={dialog} sellerId={seller} />;
}
