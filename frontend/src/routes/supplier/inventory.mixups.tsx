import { createFileRoute } from '@tanstack/react-router';

import { MixupsScreen } from '@/features/warehouse/mixups/MixupsScreen';

/** SCR-323 Przesorty: hints that two products were swapped. */
export const Route = createFileRoute('/supplier/inventory/mixups')({
  component: MixupsScreen,
  staticData: { crumb: { label: 'warehouse.nav.mixups' } },
});
