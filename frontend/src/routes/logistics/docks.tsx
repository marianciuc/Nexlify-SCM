import { createFileRoute } from '@tanstack/react-router';

import { DocksScreen } from '@/features/logistics/docks/DocksScreen';

/** SCR-413 Doki i sloty. */
export const Route = createFileRoute('/logistics/docks')({
  component: DocksScreen,
  staticData: { crumb: { label: 'logistics.docks.title' } },
});
