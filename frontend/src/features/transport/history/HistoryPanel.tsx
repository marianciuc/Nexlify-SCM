import { History } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useFleetAudit } from '@/api/logistics';
import { Section } from '@/components/layout/Section';
import { Skeleton } from '@/components/ui/skeleton';
import { formatDateTime } from '@/lib/format';

import { ChangeDiff, useAuditWhat } from './ChangeDiff';

export interface HistoryPanelProps {
  /** One object type (`VEHICLE`); absent with `types` = a few types, absent without = everything. */
  entityType?: string;
  /** Several object types (the settings screen: planning parameters, crew rates, own delivery); filtered on the client. */
  types?: readonly string[];
  /** One object (a vehicle slug, a driver id, a depot code); absent = every object of the type. */
  entityId?: string;
  /** How many rows to show; the newest first. */
  limit?: number;
}

/** Panel "Historia" on a vehicle, driver, depot or settings screen: who changed what and when, before -> after. */
export function HistoryPanel({ entityType, types, entityId, limit = 10 }: HistoryPanelProps) {
  const { t } = useTranslation();
  const what = useAuditWhat();
  const query = useFleetAudit({ entityType, entityId, limit: types ? 200 : limit });
  const rows = (types ? (query.data ?? []).filter(row => types.includes(row.entityType)) : (query.data ?? [])).slice(0, limit);
  return (
    <Section title={t('transport.history.panelTitle')} data-testid='history-panel' contentClassName='p-0'>
      {query.isLoading ? (
        <div className='flex flex-col gap-2 p-4'>
          <Skeleton className='h-4 w-2/3' />
          <Skeleton className='h-4 w-1/2' />
        </div>
      ) : query.isError ? (
        <p role='alert' className='type-body p-4 text-muted-foreground'>
          {t('transport.history.loadError')}
        </p>
      ) : rows.length === 0 ? (
        <p className='type-body flex items-center gap-2 p-4 text-muted-foreground'>
          <History aria-hidden className='size-4' />
          {t('transport.history.empty')}
        </p>
      ) : (
        <ol className='divide-y divide-border'>
          {rows.map(row => (
            <li key={row.id} className='flex flex-col gap-1 px-4 py-3'>
              <div className='flex flex-wrap items-baseline justify-between gap-x-3'>
                <span className='type-body-strong'>{what(row)}</span>
                <time dateTime={row.at} className='type-caption text-muted-foreground'>
                  {formatDateTime(row.at)}
                </time>
              </div>
              <span className='type-caption text-muted-foreground'>{row.actorEmail}</span>
              <ChangeDiff row={row} />
            </li>
          ))}
        </ol>
      )}
    </Section>
  );
}
HistoryPanel.displayName = 'HistoryPanel';
