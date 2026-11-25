import { createFileRoute } from '@tanstack/react-router';

import { ReviewQueueScreen } from '@/features/finance/risk/ReviewQueueScreen';

/** SCR-605 Kolejka weryfikacji ryzyka — `/admin/risk/reviews`, roles FIN MOD (vault 82). */
export const Route = createFileRoute('/admin/risk/reviews/')({
  component: ReviewQueueScreen,
  staticData: { crumb: { label: 'finance.nav.queueCrumb' } },
});
