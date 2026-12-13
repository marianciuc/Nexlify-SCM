import { ArrowRight } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { FleetAuditView } from '@/api/logistics';
import { EMPTY_VALUE } from '@/lib/format';

/** One value of the before / after maps: arrays are joined, objects shown as JSON, null/empty as a dash. */
export function formatAuditValue(value: unknown, translate?: AuditValueTranslate): string {
  if (value === null || value === undefined || value === '') return EMPTY_VALUE;
  if (Array.isArray(value)) return value.length ? value.map(v => formatAuditValue(v, translate)).join(', ') : EMPTY_VALUE;
  if (typeof value === 'object') return JSON.stringify(value);
  if (typeof value === 'boolean') return translate ? translate(String(value)) : String(value);
  // Enum codes (AVAILABLE, TRUCK_12T, MANUAL ...) are translated when known; anything else stays as sent.
  if (translate && typeof value === 'string' && ENUM_CODE.test(value)) return translate(value);
  return String(value);
}

/** Looks a raw audit value up in `transport.history.values`; unknown values come back unchanged. */
export type AuditValueTranslate = (raw: string) => string;
const ENUM_CODE = /^[A-Z][A-Z0-9_]*$/;

/** `before -> after` of the changed fields of one history row ("Pole: A -> B"); a creation lists the new values only. */
export function ChangeDiff({ row }: { row: Pick<FleetAuditView, 'before' | 'after'> }) {
  const { t } = useTranslation();
  const keys = Object.keys(row.after ?? row.before ?? {});
  const value = (raw: unknown) =>
    formatAuditValue(raw, code => t(`transport.history.values.${code}`, { defaultValue: code }));
  if (keys.length === 0) return <span className='text-muted-foreground'>{EMPTY_VALUE}</span>;
  return (
    <ul className='flex min-w-0 flex-col gap-0.5' data-testid='change-diff'>
      {keys.map(key => {
        const label = t(`transport.history.fields.${key}`, { defaultValue: key });
        const after = value(row.after?.[key]);
        return (
          <li key={key} className='flex min-w-0 flex-wrap items-baseline gap-x-1.5 type-caption'>
            <span className='text-muted-foreground'>{label}:</span>
            {row.before ? (
              <>
                <span className='text-muted-foreground line-through decoration-muted-foreground/50'>
                  {value(row.before[key])}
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
