import { createFileRoute } from '@tanstack/react-router';

import { StocktakeListScreen } from '@/features/warehouse/stocktake/StocktakeListScreen';

/** SCR-311 Inwentaryzacje (+ DLG-308 via `?dialog=DLG-308`). */
export const Route = createFileRoute('/supplier/inventory/stocktakes/')({
  component: StocktakeListScreen,
});
