import { X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCounterpartiesQuery, useCounterpartyQuery, type CounterpartyView } from '@/api/trade';
import { Combobox, type ComboboxOption } from '@/components/forms/Combobox';
import { Button } from '@/components/ui/button';

const SEARCH_DEBOUNCE_MS = 250;
const PAGE_SIZE = 20;

export interface CounterpartyPickerProps {
  /** Id of the chosen counterparty; `null` / `undefined` = none. */
  value: string | null | undefined;
  onChange: (counterparty: CounterpartyView | null) => void;
  /** Read-only: a document of an order keeps the counterparty of the order. */
  disabled?: boolean;
  /** Shows an explicit clear control next to a chosen counterparty. */
  clearable?: boolean;
  /** Only customers / only suppliers; none = both (a returned delivery to a supplier is a WZ to a supplier). */
  kind?: 'CUSTOMER' | 'SUPPLIER';
  placeholder?: string;
  id?: string;
  'aria-label'?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
}

function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = React.useState(value);
  React.useEffect(() => {
    const timer = window.setTimeout(() => setDebounced(value), delayMs);
    return () => window.clearTimeout(timer);
  }, [value, delayMs]);
  return debounced;
}

/** Searchable field of the company's active counterparties (`GET /counterparties?q=`), keyed by the search text. */
export function CounterpartyPicker({
  value,
  onChange,
  disabled,
  clearable = true,
  kind,
  placeholder,
  id,
  ...aria
}: CounterpartyPickerProps) {
  const { t } = useTranslation();
  const [query, setQuery] = React.useState('');
  const q = useDebounced(query.trim(), SEARCH_DEBOUNCE_MS);
  const search = useCounterpartiesQuery({ q, kind: kind ?? '', status: 'ACTIVE', page: 0, size: PAGE_SIZE });
  // the chosen counterparty may be archived or beyond the first page: it is looked up by id to be shown
  const chosen = useCounterpartyQuery(value ?? undefined);
  const waiting = query.trim() !== q || (search.isFetching && search.isPlaceholderData);

  const rows = React.useMemo(() => {
    const found = search.data?.content ?? [];
    return chosen.data && !found.some(c => c.id === chosen.data!.id) ? [chosen.data, ...found] : found;
  }, [search.data, chosen.data]);

  const options = React.useMemo<ComboboxOption[]>(
    () =>
      rows.map(c => ({
        value: c.id,
        label: c.name,
        description: [c.nip ? `NIP ${c.nip}` : null, c.city].filter(Boolean).join(' · '),
      })),
    [rows]
  );

  return (
    <div className='flex items-center gap-2'>
      <div className='min-w-0 flex-1'>
        <Combobox
          id={id}
          options={options}
          value={value ?? undefined}
          disabled={disabled}
          onChange={next => {
            // picking the chosen one again answers `undefined`: that is not a clear
            const picked = next ? rows.find(c => c.id === next) : undefined;
            if (picked) onChange(picked);
          }}
          onSearch={setQuery}
          loading={waiting}
          placeholder={placeholder ?? t('trade.docs.counterpartyPlaceholder')}
          searchPlaceholder={t('trade.docs.counterpartySearch')}
          emptyTitle={t('trade.docs.counterpartyEmpty')}
          {...aria}
        />
      </div>
      {clearable && value && !disabled ? (
        <Button
          type='button'
          variant='ghost'
          size='sm'
          onClick={() => onChange(null)}
          aria-label={t('trade.docs.counterpartyClear')}
        >
          <X aria-hidden />
        </Button>
      ) : null}
    </div>
  );
}
