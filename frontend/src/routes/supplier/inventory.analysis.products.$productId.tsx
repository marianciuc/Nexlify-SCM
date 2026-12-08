import { createFileRoute } from '@tanstack/react-router';

import { AnalysisPendingScreen } from '@/features/analysis/AnalysisPendingScreen';

/** SCR-A02 Produkt — prognoza i obliczenia. Addressed by the product id. */
export const Route = createFileRoute('/supplier/inventory/analysis/products/$productId')({
  component: () => <AnalysisPendingScreen screen='product' />,
});
