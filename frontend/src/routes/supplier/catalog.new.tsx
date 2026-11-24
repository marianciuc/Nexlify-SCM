import { createFileRoute } from '@tanstack/react-router';

import { isNewProductStep, type NewProductStep } from '@/features/supplier/catalog/draft';
import { NewProductScreen } from '@/features/supplier/catalog/NewProductScreen';

type NewProductSearch = { step: NewProductStep; dialog?: string; from?: string };

/**
 * SCR-206…211 Nowy produkt (SAL, OWN): `?step=find|offer|proposal|price|stock|review`.
 * Overlays: DLG-207 Skaner, DRW-201 Podobne produkty, DLG-206 GTIN już istnieje (`?dialog=`).
 */
export const Route = createFileRoute('/supplier/catalog/new')({
  validateSearch: (search: Record<string, unknown>): NewProductSearch => ({
    step: isNewProductStep(search.step) ? search.step : 'find',
    ...(typeof search.dialog === 'string' ? { dialog: search.dialog } : {}),
    ...(typeof search.from === 'string' ? { from: search.from } : {}),
  }),
  component: NewProductRoute,
  staticData: { crumb: { label: 'supplier.sales.crumbs.newProduct' } },
});

function NewProductRoute() {
  const { step, from } = Route.useSearch();
  return <NewProductScreen key={from ?? 'new'} step={step} from={from} />;
}
