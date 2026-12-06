export const productPath = (id: string) => `/supplier/inventory/products/${encodeURIComponent(id)}`;

/** Locale key suffix of the "fill in … to publish" hint for what a product still lacks. */
export const publishBlockedKey = (blockers: Array<'gtin' | 'category'>) =>
  blockers.length === 2 ? 'both' : (blockers[0] ?? 'both');
