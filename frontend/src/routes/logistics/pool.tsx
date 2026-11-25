import { createFileRoute } from '@tanstack/react-router';

import { PoolScreen } from '@/features/logistics/pool/PoolScreen';

/** SCR-404 Pula przesyłek. */
export const Route = createFileRoute('/logistics/pool')({
  component: PoolScreen,
  staticData: { crumb: { label: 'logistics.pool.title' } },
});
