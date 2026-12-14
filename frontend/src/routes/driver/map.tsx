import { createFileRoute } from '@tanstack/react-router';

import { MapScreen } from '@/features/driver/map/MapScreen';

/** SCR-506 Mapa trasy. */
export const Route = createFileRoute('/driver/map')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: MapScreen,
  staticData: { crumb: { label: 'map' } },
});
