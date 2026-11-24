import { createFileRoute } from '@tanstack/react-router';

import { StockScreen } from '@/features/warehouse/stock/StockScreen';

/** SCR-302 Stany magazynowe — warehouse landing (82 §2.4). */
export const Route = createFileRoute('/supplier/inventory/stock')({
  component: StockScreen,
  staticData: { crumb: { label: 'warehouse.nav.stock' } },
});
