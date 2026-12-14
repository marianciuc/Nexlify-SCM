import { createColumnHelper } from '@tanstack/react-table';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { NotificationCategory, NotificationChannel, NotificationPreferences } from '@/api/account';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { Switch } from '@/components/ui/switch';

const CATEGORIES: NotificationCategory[] = ['orders', 'invoices', 'rfq', 'risk', 'platform'];
const CHANNELS: NotificationChannel[] = ['inApp', 'email'];

interface Row {
  category: NotificationCategory;
}

export interface NotificationPreferencesMatrixProps {
  value: NotificationPreferences;
  onChange: (next: NotificationPreferences) => void;
  disabled?: boolean;
}

/**
 * SCR-015 category × channel matrix (WS in-app, e-mail). Transactional e-mails are locked on
 * ("Zawsze (transakcyjne)", 82 SCR-015). Built on the shared DataTable (card list below `md`).
 */
export function NotificationPreferencesMatrix({ value, onChange, disabled }: NotificationPreferencesMatrixProps) {
  const { t } = useTranslation();

  const toggle = React.useCallback(
    (category: NotificationCategory, channel: NotificationChannel, enabled: boolean) => {
      const current = value.categories[category];
      onChange({
        ...value,
        categories: { ...value.categories, [category]: { ...current, [channel]: { ...current[channel], enabled } } },
      });
    },
    [onChange, value]
  );

  const columns = React.useMemo<DataTableColumn<Row>[]>(() => {
    const helper = createColumnHelper<Row>();
    return [
      helper.accessor('category', {
        header: t('shell.preferences.category'),
        cell: (info) => <span className='type-body text-foreground'>{t(`shell.preferences.categories.${info.getValue()}`)}</span>,
        meta: { mobile: 'title' },
        enableSorting: false,
      }),
      ...CHANNELS.map((channel) =>
        helper.display({
          id: channel,
          header: t(`shell.preferences.channels.${channel}`),
          meta: { width: '200px', label: t(`shell.preferences.channels.${channel}`) },
          cell: ({ row }) => {
            const setting = value.categories[row.original.category][channel];
            const label = t(`shell.preferences.categories.${row.original.category}`);
            const state = setting.locked
              ? t('shell.preferences.always')
              : setting.enabled
                ? t('shell.preferences.on')
                : t('shell.preferences.off');
            return (
              <label className='flex items-center gap-2'>
                <Switch
                  size='sm'
                  checked={setting.enabled}
                  locked={setting.locked}
                  disabled={disabled}
                  onCheckedChange={(next) => toggle(row.original.category, channel, next)}
                  aria-label={`${label} — ${t(`shell.preferences.channels.${channel}`)}`}
                />
                <span className='type-body truncate text-foreground'>{state}</span>
              </label>
            );
          },
        })
      ),
    ];
  }, [disabled, t, toggle, value.categories]);

  return (
    <DataTable
      label={t('shell.preferences.matrixLabel')}
      columns={columns}
      data={CATEGORIES.map((category) => ({ category }))}
      getRowId={(row) => row.category}
      density='compact'
    />
  );
}
NotificationPreferencesMatrix.displayName = 'NotificationPreferencesMatrix';
