import { useNavigate, useSearch } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { History } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { AUDIT_ENTITY_TYPES, useFleetAudit, type FleetAuditView } from '@/api/logistics';
import { TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { DatePicker } from '@/components/forms/DatePicker';
import { Field } from '@/components/forms/FormField';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { formatDateTime, fromIsoDay, toIsoDay } from '@/lib/format';
import { ListPage } from '@/patterns';

import { ChangeDiff, useAuditWhat } from './ChangeDiff';

/** Filters of "Historia zmian" as they live in the URL (`?type=VEHICLE&actor=…&from=2026-12-01&to=2026-12-08`). */
export interface HistorySearch {
  type?: string;
  actor?: string;
  from?: string;
  to?: string;
}

const ALL = '__all__';
const ISO_DAY = /^\d{4}-\d{2}-\d{2}$/;

/** Route `validateSearch`: keeps the known filters, drops anything malformed. */
export function validateHistorySearch(search: Record<string, unknown>): HistorySearch {
  const text = (key: string) => (typeof search[key] === 'string' && search[key] ? (search[key] as string) : undefined);
  const day = (key: string) => (text(key) && ISO_DAY.test(text(key)!) ? text(key) : undefined);
  const type = text('type');
  return {
    ...(type && (AUDIT_ENTITY_TYPES as readonly string[]).includes(type) ? { type } : {}),
    ...(text('actor') ? { actor: text('actor') } : {}),
    ...(day('from') ? { from: day('from') } : {}),
    ...(day('to') ? { to: day('to') } : {}),
  };
}

const col = createColumnHelper<FleetAuditView>();

/** SCR-TR12 Historia zmian (/transport/history): who, when, what, before -> after; filters type, author, period. */
export function HistoryScreen() {
  const { t } = useTranslation();
  const what = useAuditWhat();
  const navigate = useNavigate();
  const search = useSearch({ strict: false }) as HistorySearch;
  const filters = React.useMemo(
    () => ({ type: search.type, actor: search.actor, from: search.from, to: search.to }),
    [search.type, search.actor, search.from, search.to]
  );
  const query = useFleetAudit({ entityType: filters.type, actor: filters.actor, from: filters.from, to: filters.to, limit: 200 });

  const setFilter = React.useCallback(
    (patch: Partial<HistorySearch>) =>
      void navigate({
        search: ((prev: HistorySearch) => {
          const next: Record<string, unknown> = { ...prev, ...patch };
          for (const key of Object.keys(next)) if (!next[key]) delete next[key];
          return next;
        }) as never,
        replace: true,
      }),
    [navigate]
  );

  // The author box is typed freely; the URL follows after a pause so that every key press is not a request.
  const [actorDraft, setActorDraft] = React.useState(filters.actor ?? '');
  React.useEffect(() => setActorDraft(filters.actor ?? ''), [filters.actor]);
  React.useEffect(() => {
    if (actorDraft.trim() === (filters.actor ?? '')) return;
    const id = window.setTimeout(() => setFilter({ actor: actorDraft.trim() || undefined }), 400);
    return () => window.clearTimeout(id);
  }, [actorDraft, filters.actor, setFilter]);

  const columns = React.useMemo(
    () => [
      col.accessor('actorEmail', {
        header: t('transport.history.col.who'),
        meta: { width: '220px', mobile: 'subtitle' },
        cell: c => <TextCell title={c.getValue()}>{c.getValue()}</TextCell>,
      }),
      col.accessor('at', {
        header: t('transport.history.col.when'),
        meta: { width: '150px', mobile: 'trailing' },
        cell: c => <TextCell>{formatDateTime(c.getValue())}</TextCell>,
      }),
      col.display({
        id: 'what',
        header: t('transport.history.col.what'),
        meta: { width: '260px', mobile: 'title' },
        cell: c => <TextCell className='font-medium'>{what(c.row.original)}</TextCell>,
      }),
      col.display({
        id: 'change',
        header: t('transport.history.col.change'),
        cell: c => <ChangeDiff row={c.row.original} />,
      }),
    ],
    [t, what]
  );

  const filterRow = (
    <div className='flex flex-wrap items-end gap-3' role='search' aria-label={t('transport.history.filters')}>
      <Field label={t('transport.history.type')} className='w-48'>
        <Select value={filters.type ?? ALL} onValueChange={v => setFilter({ type: v === ALL ? undefined : v })}>
          <SelectTrigger className='w-full' aria-label={t('transport.history.type')}>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ALL}>{t('transport.history.allTypes')}</SelectItem>
            {AUDIT_ENTITY_TYPES.map(type => (
              <SelectItem key={type} value={type}>
                {t(`transport.history.entity.${type}`)}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      <Field label={t('transport.history.actor')} className='w-64'>
        <Input
          type='search'
          value={actorDraft}
          onChange={e => setActorDraft(e.target.value)}
          placeholder={t('transport.history.actorPlaceholder')}
          aria-label={t('transport.history.actor')}
        />
      </Field>
      <Field label={t('transport.history.from')} className='w-44'>
        <DatePicker
          mode='single'
          value={filters.from ? fromIsoDay(filters.from) : undefined}
          onChange={date => setFilter({ from: date ? toIsoDay(date) : undefined })}
          placeholder={t('transport.history.anyDate')}
          aria-label={t('transport.history.from')}
        />
      </Field>
      <Field label={t('transport.history.to')} className='w-44'>
        <DatePicker
          mode='single'
          value={filters.to ? fromIsoDay(filters.to) : undefined}
          onChange={date => setFilter({ to: date ? toIsoDay(date) : undefined })}
          placeholder={t('transport.history.anyDate')}
          aria-label={t('transport.history.to')}
        />
      </Field>
    </div>
  );

  return (
    <ListPage
      header={{ title: t('transport.history.title'), subtitle: t('transport.history.subtitle') }}
      above={filterRow}
      table={{
        label: t('transport.history.title'),
        columns,
        data: query.data ?? [],
        getRowId: row => row.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        empty: (
          <EmptyState
            size='inline'
            icon={History}
            title={t('transport.history.emptyTitle')}
            description={t('transport.history.emptyBody')}
          />
        ),
      }}
    />
  );
}
HistoryScreen.displayName = 'HistoryScreen';
