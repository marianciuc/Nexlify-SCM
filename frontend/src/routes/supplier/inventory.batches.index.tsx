import { createFileRoute } from '@tanstack/react-router';

import { BatchesScreen } from '@/features/warehouse/batches/BatchesScreen';

/** SCR-303 Partie (+ DLG-303 via `?dialog=DLG-303`). */
export const Route = createFileRoute('/supplier/inventory/batches/')({
  component: BatchesScreen,
});
