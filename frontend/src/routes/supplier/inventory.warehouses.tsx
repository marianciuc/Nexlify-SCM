import { createFileRoute } from '@tanstack/react-router';

import { WarehousesScreen } from '@/features/warehouse/warehouses/WarehousesScreen';

/** SCR-301 Magazyny (+ DLG-301 via `?dialog=DLG-301`). */
export const Route = createFileRoute('/supplier/inventory/warehouses')({
  component: WarehousesScreen,
  staticData: { crumb: { label: 'warehouse.warehouses.crumb' } },
});
