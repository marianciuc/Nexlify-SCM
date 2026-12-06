import { createFileRoute } from '@tanstack/react-router';

import { OpeningStockScreen } from '@/features/warehouse/import/OpeningStockScreen';

/** SCR-322 Import stanów otwarcia. */
export const Route = createFileRoute('/supplier/inventory/import')({
  component: OpeningStockScreen,
  staticData: { crumb: { label: 'warehouse.nav.import' } },
});
