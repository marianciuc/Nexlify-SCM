import * as React from 'react';

import { Input } from '@/components/ui/input';

import { parseDecimal } from '../warehouse/documents/form-model';

/** A net price as text for an input: decimal comma, at least 2 and at most 4 decimals (`24,70`, `12,4375`). */
export function priceText(value: number): string {
  const full = value.toFixed(4).replace('.', ',');
  return full.replace(/(,\d\d\d?)0+$/, '$1').replace(/(,\d\d)0$/, '$1');
}

/** What an input shows once it loses focus: a valid price with fewer than 2 decimals gets padded (`21` -> `21,00`). */
export function padPrice(text: string): string {
  if (!text.trim()) return text;
  const n = parseDecimal(text);
  if (n === null) return text;
  const decimals = text.trim().split(/[.,]/)[1]?.length ?? 0;
  return decimals >= 2 ? text : priceText(n);
}

/** Price field: normalises to at least two decimals when it is left (not while typing). */
export function PriceInput({
  value,
  onValueChange,
  ...props
}: Omit<React.ComponentProps<typeof Input>, 'value' | 'onChange'> & {
  value: string;
  onValueChange: (value: string) => void;
}) {
  return (
    <Input
      {...props}
      value={value}
      onChange={e => onValueChange(e.target.value)}
      onBlur={e => {
        const padded = padPrice(value);
        if (padded !== value) onValueChange(padded);
        props.onBlur?.(e);
      }}
    />
  );
}
