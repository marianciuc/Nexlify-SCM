import { RadioGroup as RadioGroupPrimitive } from 'radix-ui';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { TierBadge, type TierLevel } from '@/components/status/TierBadge';
import { RadioGroup } from '@/components/ui/radio-group';
import { currentLanguage, formatMoney, formatTime, intlLocale, TIME_ZONE, type DateInput } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `DeliveryWindowOption` (18:2796) `State`. Selected / Unavailable come from the radio group. */
export type DeliveryWindowState = 'Default' | 'Selected' | 'Unavailable';

/** Group of delivery windows (radio semantics: one tab stop, arrow keys). Grid 5 days × 3 windows on SCR-105. */
export function DeliveryWindowGroup({ className, ...props }: React.ComponentProps<typeof RadioGroup>) {
  return <RadioGroup data-slot='delivery-window-group' className={cn('grid grid-cols-[repeat(auto-fill,minmax(160px,1fr))] gap-3', className)} {...props} />;
}

DeliveryWindowGroup.displayName = 'DeliveryWindowGroup';

/** `Czw 20.11` — short weekday (capitalised) + day.month, Europe/Warsaw. */
export function formatWindowDay(value: DateInput): string {
  if (value === null || value === undefined || value === '') return '';
  const d = value instanceof Date ? value : new Date(value);
  const locale = intlLocale(currentLanguage());
  const weekday = new Intl.DateTimeFormat(locale, { weekday: 'short', timeZone: TIME_ZONE }).format(d).replace(/\.$/, '');
  const dm = new Intl.DateTimeFormat(locale, { day: '2-digit', month: '2-digit', timeZone: TIME_ZONE }).format(d).replace(/\/|\.$/g, m => (m === '/' ? '.' : ''));
  return `${weekday.charAt(0).toUpperCase()}${weekday.slice(1)} ${dm}`;
}

export interface DeliveryWindowOptionProps extends Omit<React.ComponentProps<typeof RadioGroupPrimitive.Item>, 'children'> {
  start: DateInput;
  end: DateInput;
  /**
   * Delivery risk → TierBadge `delivery` (hidden for unavailable windows). The badge has no ⓘ popover here:
   * the option itself is the radio button and must not nest another interactive control.
   */
  risk?: TierLevel;
  /** Surcharge (net decimal string); `"0"` / omitted → no line. */
  surcharge?: string;
  /** No free slots — renders the Unavailable state and disables the radio. */
  unavailable?: boolean;
  /** Force the visual state (gallery only); normally derived from the group value. */
  forceState?: DeliveryWindowState;
}

/** One delivery window in the order wizard (SCR-105): day, time range, delivery risk, surcharge. */
export function DeliveryWindowOption({
  start,
  end,
  risk,
  surcharge,
  unavailable = false,
  forceState,
  className,
  disabled,
  ...props
}: DeliveryWindowOptionProps) {
  const { t } = useTranslation();
  const isDisabled = unavailable || disabled;
  const range = `${formatTime(start)} – ${formatTime(end)}`;
  return (
    <RadioGroupPrimitive.Item
      data-slot='delivery-window-option'
      data-force-state={forceState}
      disabled={isDisabled}
      className={cn(
        'group/window flex w-full flex-col items-start gap-1.5 rounded-lg border border-border bg-card p-3 text-left outline-none transition-colors',
        'hover:bg-accent/50 focus-visible:ring-[3px] focus-visible:ring-ring/50',
        'data-[state=checked]:border-primary data-[state=checked]:bg-accent data-[state=checked]:ring-1 data-[state=checked]:ring-inset data-[state=checked]:ring-primary',
        forceState === 'Selected' && 'border-primary bg-accent ring-1 ring-inset ring-primary',
        'disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:bg-card',
        className
      )}
      {...props}
    >
      <span className='type-caption-strong text-muted-foreground'>{formatWindowDay(start)}</span>
      <span className='type-body-strong tabular-nums text-foreground'>{range}</span>
      {!unavailable && risk ? <TierBadge scale='delivery' level={risk} /> : null}
      <span className='type-caption text-muted-foreground'>
        {unavailable
          ? t('domain.deliveryWindow.noSlots')
          : surcharge && Number(surcharge) !== 0
            ? `+${formatMoney(surcharge)}`
            : t('domain.deliveryWindow.noSurcharge')}
      </span>
    </RadioGroupPrimitive.Item>
  );
}

DeliveryWindowOption.displayName = 'DeliveryWindowOption';
