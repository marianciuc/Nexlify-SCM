import { useTranslation } from 'react-i18next';

import type { CourierTimelineEntry } from '@/api/logistics/courier';
import { formatDateTime } from '@/lib/format';

/** Status history of a parcel, newest first. `note` / `providerStatus` are the carrier's own words and shown as they are. */
export function CourierTimeline({ entries, testId = 'courier-timeline' }: { entries: CourierTimelineEntry[]; testId?: string }) {
  const { t } = useTranslation();
  const ordered = [...entries].sort((a, b) => b.at.localeCompare(a.at));
  if (ordered.length === 0) return <p className='type-body text-muted-foreground'>{t('courier.timeline.empty')}</p>;
  return (
    <ol data-testid={testId} aria-label={t('courier.timeline.title')} className='flex flex-col gap-3'>
      {ordered.map((entry, i) => (
        <li key={`${entry.at}-${entry.status}-${i}`} className='flex gap-3'>
          <span aria-hidden className={`mt-1.5 size-2 shrink-0 rounded-full ${i === 0 ? 'bg-primary' : 'bg-border'}`} />
          <div className='flex min-w-0 flex-col'>
            <span className='type-body-strong'>{t(`status.courier.${entry.status}`)}</span>
            <span className='type-caption text-muted-foreground'>
              {formatDateTime(entry.at)}
              {entry.providerStatus ? ` · ${entry.providerStatus}` : ''}
            </span>
            {entry.note ? <span className='type-caption text-muted-foreground'>{entry.note}</span> : null}
          </div>
        </li>
      ))}
    </ol>
  );
}
