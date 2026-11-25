import type { TFunction } from 'i18next';

import { formatDate } from '@/lib/format';

/** `01.11.2026 – 31.01.2027`, or `od 01.01.2027` for an open-ended period. */
export function periodLabel(from: string, to: string | null, t: TFunction): string {
  return to ? `${formatDate(from)} – ${formatDate(to)}` : t('supplier.sales.pricing.from', { date: formatDate(from) });
}

/** `Date` → `YYYY-MM-DD` in local time (DatePicker values → API dates). */
export function toIsoDay(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** `YYYY-MM-DD` → local noon `Date` (no timezone edge). */
export const fromIsoDay = (day: string): Date => new Date(`${day.slice(0, 10)}T12:00:00`);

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
