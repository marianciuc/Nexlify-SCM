import { Check, ChevronsUpDown, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Checkbox } from '@/components/ui/checkbox';
import { Command, CommandEmpty, CommandGroup, CommandInput, CommandItem, CommandList } from '@/components/ui/command';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { Spinner } from '@/components/ui/spinner';
import { cn } from '@/lib/utils';

export interface ComboboxOption {
  value: string;
  label: string;
  /** Secondary text (code, address). Included in the search. */
  description?: string;
  /** Short chip text in multi mode (defaults to `label`). */
  chip?: string;
  disabled?: boolean;
}

interface ComboboxBase {
  options: ComboboxOption[];
  placeholder?: string;
  searchPlaceholder?: string;
  /** Async search: called with the query; the parent loads `options`. Disables client-side filtering. */
  onSearch?: (query: string) => void;
  /** Figma State=Loading ("Szukam…"). */
  loading?: boolean;
  emptyTitle?: string;
  emptyHint?: string;
  disabled?: boolean;
  className?: string;
  id?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
  'aria-required'?: boolean;
  'aria-label'?: string;
}

/** Figma `Combobox` (9:591) Mode=Single. */
export interface SingleComboboxProps extends ComboboxBase {
  multiple?: false;
  value: string | undefined;
  onChange: (value: string | undefined) => void;
}
/** Figma `Combobox` Mode=Multi (chips). */
export interface MultiComboboxProps extends ComboboxBase {
  multiple: true;
  value: string[];
  onChange: (value: string[]) => void;
}

export type ComboboxProps = SingleComboboxProps | MultiComboboxProps;

/** Searchable select on Popover + Command: single / multi (chips), async loading, empty state. */
export function Combobox(props: ComboboxProps) {
  const { t } = useTranslation();
  const [open, setOpen] = React.useState(false);
  const [query, setQuery] = React.useState('');
  const { options, onSearch, loading = false, disabled, className, id } = props;
  const selected = props.multiple ? props.value : props.value ? [props.value] : [];
  const byValue = React.useMemo(() => new Map(options.map(o => [o.value, o])), [options]);
  // Keep labels of selected values that are not in the current (async) result list.
  const known = React.useRef(new Map<string, ComboboxOption>());
  options.forEach(o => known.current.set(o.value, o));
  const optionFor = (value: string) => byValue.get(value) ?? known.current.get(value);

  const toggle = (value: string) => {
    if (props.multiple) {
      props.onChange(selected.includes(value) ? selected.filter(v => v !== value) : [...selected, value]);
    } else {
      props.onChange(value === props.value ? undefined : value);
      setOpen(false);
    }
  };

  const placeholder = props.placeholder ?? t('form.combobox.placeholder');

  return (
    <Popover
      open={open}
      onOpenChange={next => {
        setOpen(next);
        if (!next) setQuery('');
      }}
    >
      <PopoverTrigger asChild>
        <button
          type='button'
          id={id}
          role='combobox'
          aria-expanded={open}
          aria-haspopup='listbox'
          aria-invalid={props['aria-invalid'] || undefined}
          aria-describedby={props['aria-describedby']}
          aria-required={props['aria-required']}
          aria-label={props['aria-label']}
          disabled={disabled}
          data-slot='combobox'
          data-mode={props.multiple ? 'Multi' : 'Single'}
          className={cn(
            'flex min-h-9 w-full items-center gap-2 rounded-md border border-input bg-card px-3 py-1 text-left type-body outline-none transition-[color,box-shadow]',
            'focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:cursor-not-allowed disabled:opacity-50 dark:bg-input/30',
            'aria-invalid:border-destructive aria-expanded:border-ring',
            className
          )}
        >
          <span className='flex min-w-0 flex-1 flex-wrap items-center gap-1'>
            {selected.length === 0 ? (
              <span className='truncate text-muted-foreground'>{placeholder}</span>
            ) : props.multiple ? (
              selected.map(value => {
                const option = optionFor(value);
                const text = option?.chip ?? option?.label ?? value;
                return (
                  <span
                    key={value}
                    className='inline-flex h-5.5 items-center gap-1 rounded-sm border border-border bg-muted px-1.5 type-caption-strong text-foreground'
                  >
                    {text}
                    {/* Mouse shortcut only (no nested interactive role inside the trigger button);
                        keyboard users deselect in the list. */}
                    <span
                      aria-hidden='true'
                      title={t('form.combobox.remove', { label: text })}
                      className='inline-flex rounded-sm text-muted-foreground hover:text-foreground'
                      onPointerDown={e => e.preventDefault()}
                      onClick={e => {
                        e.stopPropagation();
                        toggle(value);
                      }}
                    >
                      <X aria-hidden='true' className='size-3' />
                    </span>
                  </span>
                );
              })
            ) : (
              <span className='truncate text-foreground'>{optionFor(selected[0] ?? '')?.label ?? selected[0]}</span>
            )}
          </span>
          <ChevronsUpDown aria-hidden='true' className='size-4 shrink-0 text-muted-foreground' />
        </button>
      </PopoverTrigger>
      <PopoverContent className='w-(--radix-popover-trigger-width) min-w-60 p-0' align='start'>
        <Command shouldFilter={!onSearch}>
          <CommandInput
            value={query}
            onValueChange={q => {
              setQuery(q);
              onSearch?.(q);
            }}
            placeholder={props.searchPlaceholder ?? t('form.combobox.search')}
          />
          <CommandList>
            {loading ? (
              <div className='flex justify-center py-6'>
                <Spinner label={t('form.combobox.searching')} />
              </div>
            ) : (
              <>
                <CommandEmpty className='grid gap-0.5 px-4 py-6 text-center'>
                  <span className='type-body-strong text-foreground'>{props.emptyTitle ?? t('form.combobox.empty')}</span>
                  <span className='type-caption text-muted-foreground'>{props.emptyHint ?? t('form.combobox.emptyHint')}</span>
                </CommandEmpty>
                <CommandGroup>
                  {options.map(option => {
                    const isSelected = selected.includes(option.value);
                    return (
                      <CommandItem
                        key={option.value}
                        value={`${option.label} ${option.description ?? ''} ${option.value}`}
                        disabled={option.disabled}
                        onSelect={() => toggle(option.value)}
                        aria-selected={isSelected}
                        className='gap-2'
                      >
                        {props.multiple ? (
                          <Checkbox checked={isSelected} tabIndex={-1} aria-hidden='true' className='pointer-events-none' />
                        ) : null}
                        <span className='min-w-0 flex-1'>
                          <span className='block truncate'>{option.label}</span>
                          {option.description ? (
                            <span className='block truncate type-caption text-muted-foreground'>{option.description}</span>
                          ) : null}
                        </span>
                        {!props.multiple && isSelected ? <Check aria-hidden='true' className='text-primary' /> : null}
                      </CommandItem>
                    );
                  })}
                </CommandGroup>
              </>
            )}
          </CommandList>
        </Command>
      </PopoverContent>
    </Popover>
  );
}

Combobox.displayName = 'Combobox';
