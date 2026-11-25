import { createFileRoute } from '@tanstack/react-router';

import { AwardResultScreen } from '@/features/buyer/rfq/AwardResultScreen';
import { validateRfqSearch } from '@/features/buyer/rfq/shared';

/** SCR-121 Przydział zakończony (BUY, OWN). */
export const Route = createFileRoute('/buyer/requests/$requestId/result')({
  validateSearch: validateRfqSearch,
  component: AwardResultRoute,
});

function AwardResultRoute() {
  const { requestId } = Route.useParams();
  return <AwardResultScreen key={requestId} requestId={requestId} />;
}
