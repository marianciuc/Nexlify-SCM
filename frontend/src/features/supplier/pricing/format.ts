import type { TFunction } from 'i18next';

import { formatDate } from '@/lib/format';

/** `01.11.2026 – 31.01.2027`, or `od 01.01.2027` for an open-ended period. */
export function periodLabel(from: string, to: string | null, t: TFunction): string {
  return to ? `${formatDate(from)} – ${formatDate(to)}` : t('supplier.sales.pricing.from', { date: formatDate(from) });
}

/** "Kategoria: Chemia" / "Produkt: Folia stretch …" / "Wszystko (domyślna)". */
export function ruleScopeLabel(
  rule: { scope: 'category' | 'product' | 'all'; target: string | null },
  t: TFunction,
  offers: ReadonlyArray<{ id: string; productName: string }>,
): string {
  if (rule.scope === 'all') return t('supplier.sales.markup.scope.all');
  if (rule.scope === 'category') return t('supplier.sales.markup.scope.category', { name: rule.target });
  return t('supplier.sales.markup.scope.product', { name: offers.find((o) => o.id === rule.target)?.productName ?? rule.target });
}
