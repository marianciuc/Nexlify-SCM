import { createFileRoute } from '@tanstack/react-router';

import { CourierDetailScreen } from '@/features/courier/CourierDetailScreen';

/** SCR-K02 Przesyłka kurierska — szczegóły. */
export const Route = createFileRoute('/supplier/couriers/$id')({
  component: CourierRoute,
});

function CourierRoute() {
  const { id } = Route.useParams();
  return <CourierDetailScreen id={id} />;
}
