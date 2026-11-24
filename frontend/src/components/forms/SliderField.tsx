import * as React from 'react';

import { Slider } from '@/components/ui/slider';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

const defaultFormat = (value: number) => formatNumber(value);

export interface SliderFieldProps extends Omit<React.ComponentProps<typeof Slider>, 'value' | 'onValueChange' | 'children'> {
  label: React.ReactNode;
  /** One value (Figma Type=Single) or two (Type=Range). */
  value: number[];
  onValueChange: (value: number[]) => void;
  /** Formats each value for the read-out next to the label (e.g. `v => formatDelta…` / `${v} %`). */
  formatValue?: (value: number) => string;
  /** Unit appended once after the read-out (`%` → `8 – 18 %`). */
  unit?: string;
}

/** Figma `Slider` (10:564): label + mono read-out (`12 %`, `8 – 18 %`) above the shadcn Slider. */
export function SliderField({ label, value, onValueChange, formatValue = defaultFormat, unit, disabled, className, id, ...props }: SliderFieldProps) {
  const autoId = React.useId();
  const sliderId = id ?? `${autoId}-slider`;
  const labelId = `${sliderId}-label`;
  const readout = `${value.map(formatValue).join(' – ')}${unit ? `\u00a0${unit}` : ''}`;

  return (
    <div data-slot='slider-field' className={cn('grid gap-3', disabled && 'opacity-50', className)}>
      <div className='flex items-baseline gap-2'>
        <span id={labelId} className='type-body-strong text-foreground'>
          {label}
        </span>
        <output htmlFor={sliderId} className='type-mono text-muted-foreground tabular-nums'>
          {readout}
        </output>
      </div>
      <Slider
        id={sliderId}
        aria-labelledby={labelId}
        value={value}
        onValueChange={onValueChange}
        disabled={disabled}
        {...props}
      />
    </div>
  );
}

SliderField.displayName = 'SliderField';
