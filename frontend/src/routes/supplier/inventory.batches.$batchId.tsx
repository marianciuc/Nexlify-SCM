import { createFileRoute } from '@tanstack/react-router';

import { BatchTraceScreen } from '@/features/warehouse/batches/BatchTraceScreen';

/** SCR-304 Partia — śledzenie (+ DLG-303 / DLG-304 via `?dialog=`). */
export const Route = createFileRoute('/supplier/inventory/batches/$batchId')({
  component: BatchRoute,
});

function BatchRoute() {
  const { batchId } = Route.useParams();
  return <BatchTraceScreen batchId={batchId} />;
}
