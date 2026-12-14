import { createFileRoute } from '@tanstack/react-router';

import { CourierListScreen } from '@/features/courier/CourierListScreen';

/** SCR-K01 Przesyłki kurierskie (COMPANY_ADMIN, SALES_MANAGER, WAREHOUSE_*, FLEET_MANAGER; module COURIERS). */
export const Route = createFileRoute('/supplier/couriers/')({
  component: CourierListScreen,
});
