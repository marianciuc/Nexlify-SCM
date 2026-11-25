import { createFileRoute } from '@tanstack/react-router';

import { OfferDetailScreen } from '@/features/supplier/offer/OfferDetailScreen';

type OfferSearch = { dialog?: string };

/** SCR-203 Oferta — szczegóły (SAL, OWN); DLG-201 / DLG-202 / DLG-203 via `?dialog=`. */
export const Route = createFileRoute('/supplier/offers/$offerId')({
  validateSearch: (search: Record<string, unknown>): OfferSearch => (typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
  component: OfferRoute,
});

function OfferRoute() {
  const { offerId } = Route.useParams();
  return <OfferDetailScreen offerId={offerId} />;
}
