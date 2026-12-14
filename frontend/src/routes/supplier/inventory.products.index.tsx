import { createFileRoute } from '@tanstack/react-router';

import { ProductsScreen } from '@/features/warehouse/products/ProductsScreen';

/** SCR-320 Towary (+ DLG-320 / DLG-321 via `?dialog=`). */
export const Route = createFileRoute('/supplier/inventory/products/')({
  component: ProductsScreen,
});
