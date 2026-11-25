import { CalendarDays } from 'lucide-react';
import * as React from 'react';
import type { DateRange, Matcher } from 'react-day-picker';
import { enGB, pl, ru } from 'react-day-picker/locale';
import { useTranslation } from 'react-i18next';

import { Calendar } from '@/components/ui/calendar';
import { Input } from '@/components/ui/input';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { currentLanguage, formatDate, formatDateTime } from '@/lib/format';
import { cn } from '@/lib/utils';

const DAY_PICKER_LOCALE = { pl, en: enGB, ru } as const;

/** Figma `DatePicker` (10:844): Type Single / Range / DateTime × State Default / Filled / Error. */
export type DatePickerType = 'single' | 'range' | 'datetime';

interface DatePickerBase {
  placeholder?: string;
  disabled?: boolean;
  /** Days that cannot be picked (react-day-picker matcher, e.g. `{ before: new Date() }`). */
  disabledDays?: Matcher | Matcher[];
  className?: string;
  id?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
  'aria-required'?: boolean;
  'aria-label'?: string;
}

export interface SingleDatePickerProps extends DatePickerBase {
  mode: 'single';
  value: Date | undefined;
  onChange: (value: Date | undefined) => void;
}
export interface RangeDatePickerProps extends DatePickerBase {
  mode: 'range';
  value: DateRange | undefined;
  onChange: (value: DateRange | undefined) => void;
}
/** Date + time (e.g. RFQ deadline). Time is kept from the previous value when the day changes. */
export interface DateTimePickerProps extends DatePickerBase {
  mode: 'datetime';
  value: Date | undefined;
  onChange: (value: Date | undefined) => void;
}

export type DatePickerProps = SingleDatePickerProps | RangeDatePickerProps | DateTimePickerProps;

/** `HH:mm` in the browser's zone — the same zone `setHours` writes in (an input value, not display text). */
const localTime = (d: Date) => `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;

function triggerText(props: DatePickerProps): string | null {
  if (props.mode === 'range') {
    const { from, to } = props.value ?? {};
    if (!from) return null;
    return to ? `${formatDate(from)} – ${formatDate(to)}` : formatDate(from);
  }
  if (!props.value) return null;
  return props.mode === 'datetime' ? formatDateTime(props.value) : formatDate(props.value);
}

/** Popover + Calendar (pl locale, Monday first); text via `lib/format` (`20.11.2026`, `20.11.2026, 14:00`). */
export function DatePicker(props: DatePickerProps) {
  const { t } = useTranslation();
  const [open, setOpen] = React.useState(false);
  const { disabled, disabledDays, className, id } = props;
  const invalid = props['aria-invalid'] === true;
  const text = triggerText(props);
  const placeholder = props.placeholder ?? t(props.mode === 'range' ? 'form.datePicker.range' : 'form.datePicker.single');
  const locale = DAY_PICKER_LOCALE[currentLanguage()];
  const timeId = `${React.useId()}-time`;

  const setTime = (time: string) => {
    if (props.mode !== 'datetime') return;
    const [h = '0', m = '0'] = time.split(':');
    const base = props.value ? new Date(props.value) : new Date();
    base.setHours(Number(h), Number(m), 0, 0);
    props.onChange(base);
  };

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button
          type='button'
          id={id}
          disabled={disabled}
          aria-invalid={invalid || undefined}
          aria-describedby={props['aria-describedby']}
          aria-required={props['aria-required']}
          aria-label={props['aria-label']}
          data-slot='date-picker'
          data-type={props.mode}
          className={cn(
            'flex h-9 w-full min-w-50 items-center gap-2 rounded-md border border-input bg-card px-3 text-left type-body outline-none transition-[color,box-shadow]',
            'focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 disabled:cursor-not-allowed disabled:opacity-50 dark:bg-input/30',
            'aria-invalid:border-destructive aria-invalid:ring-destructive/20',
            text ? 'text-foreground' : 'text-muted-foreground',
            className
          )}
        >
          <CalendarDays aria-hidden='true' className='size-4 shrink-0 text-muted-foreground' />
          <span className='truncate tabular-nums'>{text ?? placeholder}</span>
        </button>
      </PopoverTrigger>
      <PopoverContent className='w-auto p-0' align='start'>
        {props.mode === 'range' ? (
          <Calendar
            mode='range'
            locale={locale}
            numberOfMonths={2}
            selected={props.value}
            onSelect={props.onChange}
            disabled={disabledDays}
            defaultMonth={props.value?.from}
            autoFocus
          />
        ) : (
          <Calendar
            mode='single'
            locale={locale}
            selected={props.value}
            onSelect={day => {
              if (!day) return props.onChange(undefined);
              if (props.mode === 'datetime' && props.value) {
                day.setHours(props.value.getHours(), props.value.getMinutes(), 0, 0);
              }
              props.onChange(day);
              if (props.mode === 'single') setOpen(false);
            }}
            disabled={disabledDays}
            defaultMonth={props.value}
            autoFocus
          />
        )}
        {props.mode === 'datetime' ? (
          <div className='flex items-center gap-2 border-t p-3'>
            <label htmlFor={timeId} className='type-body-strong'>
              {t('form.datePicker.time')}
            </label>
            <Input
              id={timeId}
              type='time'
              step={300}
              className='w-28 tabular-nums'
              value={props.value ? localTime(props.value) : ''}
              onChange={e => setTime(e.target.value)}
            />
          </div>
        ) : null}
      </PopoverContent>
    </Popover>
  );
}

DatePicker.displayName = 'DatePicker';
