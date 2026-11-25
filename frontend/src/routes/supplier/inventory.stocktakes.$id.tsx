import { createFileRoute } from '@tanstack/react-router';

import { StocktakeSheetScreen } from '@/features/warehouse/stocktake/StocktakeSheetScreen';

/** SCR-312 Arkusz spisu (+ DLG-309 via `?dialog=DLG-309`). */
export const Route = createFileRoute('/supplier/inventory/stocktakes/$id')({
  component: SheetRoute,
});

function SheetRoute() {
  const { id } = Route.useParams();
  return <StocktakeSheetScreen stocktakeId={id} />;
}
