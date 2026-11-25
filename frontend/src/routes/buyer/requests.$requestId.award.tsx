import { createFileRoute } from '@tanstack/react-router';

import { AwardScreen } from '@/features/buyer/rfq/AwardScreen';
import { validateRfqSearch } from '@/features/buyer/rfq/shared';

/** SCR-120 Przydział zapytania (BUY, OWN). Overlays DLG-116 / DLG-117 via `?dialog=`. */
export const Route = createFileRoute('/buyer/requests/$requestId/award')({
  validateSearch: validateRfqSearch,
  component: AwardRoute,
});

function AwardRoute() {
  const { requestId } = Route.useParams();
  return <AwardScreen key={requestId} requestId={requestId} />;
}
