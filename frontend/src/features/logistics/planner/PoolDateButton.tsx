import * as React from 'react';
import { enGB, pl, ru } from 'react-day-picker/locale';
import { useTranslation } from 'react-i18next';

import { Calendar } from '@/components/ui/calendar';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { currentLanguage } from '@/lib/format';

import { dateToIso, isoDateToDate, useLogisticsFormat } from '../shared/format';

const LOCALE = { pl, en: enGB, ru } as const;

/** 84 SCR-402.01 "Data planowania": the date in the subtitle is a link that opens a calendar. */
export function PoolDateButton({
  date,
  onChange,
}: {
  date: string;
  onChange: (date: string) => void;
}) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const [open, setOpen] = React.useState(false);
  const label = fmt.planDate(date);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button
          type='button'
          aria-label={t('logistics.planner.changeDate', { date: label })}
          className='rounded-sm underline decoration-dotted underline-offset-4 outline-none hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring'
        >
          {label}
        </button>
      </PopoverTrigger>
      <PopoverContent className='w-auto p-0' align='start'>
        <Calendar
          mode='single'
          locale={LOCALE[currentLanguage()]}
          selected={isoDateToDate(date)}
          defaultMonth={isoDateToDate(date)}
          onSelect={day => {
            if (!day) return;
            onChange(dateToIso(day));
            setOpen(false);
          }}
          autoFocus
        />
      </PopoverContent>
    </Popover>
  );
}
