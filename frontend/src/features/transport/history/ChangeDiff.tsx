import { ArrowRight } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { FleetAuditView } from '@/api/logistics';
import { EMPTY_VALUE } from '@/lib/format';

/** One value of the before / after maps: arrays are joined, objects shown as JSON, null/empty as a dash. */
export function formatAuditValue(value: unknown): string {
  if (value === null || value === undefined || value === '') return EMPTY_VALUE;
  if (Array.isArray(value)) return value.length ? value.map(formatAuditValue).join(', ') : EMPTY_VALUE;
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

/** `before -> after` of the changed fields of one history row ("Pole: A -> B"); a creation lists the new values only. */
export function ChangeDiff({ row }: { row: Pick<FleetAuditView, 'before' | 'after'> }) {
  const { t } = useTranslation();
  const keys = Object.keys(row.after ?? row.before ?? {});
  if (keys.length === 0) return <span className='text-muted-foreground'>{EMPTY_VALUE}</span>;
  return (
    <ul className='flex min-w-0 flex-col gap-0.5' data-testid='change-diff'>
      {keys.map(key => {
        const label = t(`transport.history.fields.${key}`, { defaultValue: key });
        const after = formatAuditValue(row.after?.[key]);
        return (
          <li key={key} className='flex min-w-0 flex-wrap items-baseline gap-x-1.5 type-caption'>
            <span className='text-muted-foreground'>{label}:</span>
            {row.before ? (
              <>
                <span className='text-muted-foreground line-through decoration-muted-foreground/50'>
                  {formatAuditValue(row.before[key])}
                </span>
                <ArrowRight aria-label={t('transport.history.becomes')} className='size-3 shrink-0 self-center text-muted-foreground' />
              </>
            ) : null}
            <span className='font-medium text-foreground'>{after}</span>
          </li>
        );
      })}
    </ul>
  );
}
ChangeDiff.displayName = 'ChangeDiff';

/** "Wycofanie pojazdu ZS 4521K": the action's label and the object it concerned. */
export function useAuditWhat() {
  const { t } = useTranslation();
  return (row: Pick<FleetAuditView, 'action' | 'entityLabel'>) => {
    const action = t(`transport.history.actions.${row.action}`, { defaultValue: row.action });
    return row.entityLabel ? `${action} · ${row.entityLabel}` : action;
  };
}
