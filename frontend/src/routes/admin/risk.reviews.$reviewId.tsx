import { createFileRoute } from '@tanstack/react-router';

import { ReviewDetailScreen } from '@/features/finance/risk/ReviewDetailScreen';

/** SCR-606 Weryfikacja zamówienia — `/admin/risk/reviews/$reviewId`, roles FIN MOD (vault 82) + DLG-603/604. */
export const Route = createFileRoute('/admin/risk/reviews/$reviewId')({
  validateSearch: (search: Record<string, unknown>): { dialog?: string } =>
    typeof search.dialog === 'string' ? { dialog: search.dialog } : {},
  component: ReviewDetailPage,
  staticData: { crumb: { label: 'finance.nav.queueCrumb' } },
});

function ReviewDetailPage() {
  const { reviewId } = Route.useParams();
  return <ReviewDetailScreen reviewId={reviewId} />;
}
