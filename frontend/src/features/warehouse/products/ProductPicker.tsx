import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProductsQuery, type ProductView } from '@/api/warehouse/products';
import { Combobox, type ComboboxOption } from '@/components/forms/Combobox';

import { ProductDialog } from './ProductDialog';

/** Search is sent 250 ms after the last keystroke. */
export const PRODUCT_SEARCH_DEBOUNCE_MS = 250;
const PAGE_SIZE = 20;
const CREATE_VALUE = '__new-product__';

export interface ProductPickerProps {
  /** The chosen product (`null` = none yet). */
  value: ProductView | null;
  onChange: (product: ProductView | null) => void;
  /** Adds the "＋ Nowy towar" option that opens the product dialog in place and selects the created product. */
  allowCreate?: boolean;
  disabled?: boolean;
  placeholder?: string;
  id?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
  'aria-required'?: boolean;
  'aria-label'?: string;
}

function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = React.useState(value);
  React.useEffect(() => {
    const id = window.setTimeout(() => setDebounced(value), delayMs);
    return () => window.clearTimeout(id);
  }, [value, delayMs]);
  return debounced;
}

/**
 * Searchable product field (document lines, issues). The options come from `GET /products?q=` — never from a fixed
 * list. Search is debounced (250 ms) and keyed by its text, so a slow earlier answer can never replace the result
 * of a newer search (react-query keeps one cache entry per `q`; `placeholderData` only shows the previous list
 * while the new one loads).
 */
export function ProductPicker({
  value,
  onChange,
  allowCreate = false,
  disabled,
  placeholder,
  id,
  ...aria
}: ProductPickerProps) {
  const { t } = useTranslation();
  const [query, setQuery] = React.useState('');
  const [createOpen, setCreateOpen] = React.useState(false);
  const q = useDebounced(query.trim(), PRODUCT_SEARCH_DEBOUNCE_MS);
  const search = useProductsQuery({ q, status: 'ACTIVE', page: 0, size: PAGE_SIZE });
  const waiting = query.trim() !== q || (search.isFetching && search.isPlaceholderData);

  const products = React.useMemo(() => {
    const found = search.data?.content ?? [];
    return value && !found.some(p => p.id === value.id) ? [value, ...found] : found;
  }, [search.data, value]);

  const empty = !waiting && !search.isLoading && (search.data?.content.length ?? 0) === 0;
  const noProductsYet = empty && q === '';

  const options = React.useMemo<ComboboxOption[]>(() => {
    const list = products.map<ComboboxOption>(p => ({
      value: p.id,
      label: p.name,
      description: [p.sku, p.gtin ? `GTIN ${p.gtin}` : null].filter(Boolean).join(' · '),
    }));
    if (!allowCreate) return list;
    // No product at all: the create option is the call to add the first one.
    const create: ComboboxOption = noProductsYet
      ? { value: CREATE_VALUE, label: `＋ ${t('warehouse.products.picker.createFirst')}`, description: t('warehouse.products.picker.noneYetHint') }
      : { value: CREATE_VALUE, label: `＋ ${t('warehouse.products.picker.create')}` };
    return [...list, create];
  }, [products, allowCreate, noProductsYet, t]);

  return (
    <>
      <Combobox
        id={id}
        options={options}
        value={value?.id}
        disabled={disabled}
        onChange={next => {
          if (next === CREATE_VALUE) {
            setCreateOpen(true);
            return;
          }
          onChange(next ? (products.find(p => p.id === next) ?? null) : null);
        }}
        onSearch={setQuery}
        loading={waiting}
        placeholder={placeholder ?? t('warehouse.products.picker.placeholder')}
        searchPlaceholder={t('warehouse.products.picker.search')}
        emptyTitle={t(noProductsYet ? 'warehouse.products.picker.noneYet' : 'warehouse.products.picker.empty')}
        emptyHint={t(noProductsYet ? 'warehouse.products.picker.noneYetHint' : 'warehouse.products.picker.emptyHint')}
        {...aria}
      />
      {allowCreate ? (
        <ProductDialog
          open={createOpen}
          onOpenChange={setCreateOpen}
          product={null}
          initialName={query.trim()}
          onSaved={created => {
            onChange(created);
            setCreateOpen(false);
          }}
        />
      ) : null}
    </>
  );
}
